package com.devmind.retrieval;

import com.devmind.embedding.VectorIndex.Match;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class LexicalSearch {
  private final JdbcTemplate db;
  private final MeterRegistry metrics;

  LexicalSearch(JdbcTemplate db, MeterRegistry metrics) {
    this.db = db;
    this.metrics = metrics;
  }

  // Each indexed chunk is a BM25 document. Corpus statistics stay inside the knowledge base.
  private static final String BM25 =
      """
      with corpus as materialized (
        select c.id,c.lexemes,
          (select coalesce(sum(cardinality(t.positions)),0) from unnest(c.lexemes) t) dl
        from document_chunks c join documents d on d.id=c.document_id
        where d.knowledge_base_id=? and d.status='INDEXED'
          and (cast(? as uuid) is null or c.document_id=?)
      ), stats as (select count(*) n, avg(dl) avgdl from corpus),
      terms as (
        select c.id,c.dl,t.lexeme,cardinality(t.positions) tf,count(*) over(partition by t.lexeme) df
        from corpus c cross join lateral unnest(c.lexemes) t
        where t.lexeme=any(tsvector_to_array(to_tsvector('simple', ?)))
      )
      select id,sum(ln(1+(n-df+0.5)/(df+0.5))*tf*2.2/(tf+1.2*(0.25+0.75*dl/nullif(avgdl,0)))) score
      from terms cross join stats group by id order by score desc,id limit ?
      """;

  List<Match> search(UUID kb, UUID document, String query, int limit) {
    return metrics
        .timer("devmind.lexical.search.duration")
        .record(
            () ->
                db.query(
                    BM25,
                    (rs, n) -> new Match(rs.getObject(1, UUID.class), rs.getDouble(2)),
                    kb,
                    document,
                    document,
                    query,
                    limit));
  }
}
