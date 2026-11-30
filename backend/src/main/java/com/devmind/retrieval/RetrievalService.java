package com.devmind.retrieval;

import com.devmind.embedding.VectorIndex;
import com.devmind.embedding.VectorIndex.Match;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RetrievalService {
  public enum Strategy {
    VECTOR,
    KEYWORD,
    HYBRID
  }

  public record Query(
      @NotNull UUID knowledgeBaseId,
      @NotBlank @Size(max = 4000) String question,
      @Min(1) @Max(25) Integer topK,
      Strategy strategy,
      UUID documentId,
      @DecimalMin("-1") @DecimalMax("1") Double threshold) {}

  public record Source(
      UUID chunkId,
      UUID documentId,
      String documentName,
      int chunkIndex,
      Integer page,
      String sourceUrl,
      String content,
      double score,
      Integer lineStart,
      Integer lineEnd,
      String heading) {
    public Source withContent(String excerpt) {
      return new Source(
          chunkId,
          documentId,
          documentName,
          chunkIndex,
          page,
          sourceUrl,
          excerpt,
          score,
          lineStart,
          lineEnd,
          heading);
    }

    Source withScore(double value) {
      return new Source(
          chunkId,
          documentId,
          documentName,
          chunkIndex,
          page,
          sourceUrl,
          content,
          value,
          lineStart,
          lineEnd,
          heading);
    }
  }

  public record Result(List<Source> sources, long retrievalTimeMs, Double vectorTimeMs) {}

  private final JdbcTemplate db;
  private final NamedParameterJdbcTemplate named;
  private final VectorIndex vectors;
  private final LexicalSearch lexical;
  private final RankCache cache;
  private final MeterRegistry metrics;
  private final int defaultK;
  private final double minScore;
  private final Strategy defaultStrategy;
  private final boolean rerank;
  private final String model;

  public RetrievalService(
      JdbcTemplate db,
      VectorIndex vectors,
      LexicalSearch lexical,
      RankCache cache,
      MeterRegistry metrics,
      @Value("${RETRIEVAL_TOP_K:5}") int defaultK,
      @Value("${SIMILARITY_THRESHOLD:0.28}") double minScore,
      @Value("${RETRIEVAL_STRATEGY:HYBRID}") Strategy defaultStrategy,
      @Value("${RERANK_ENABLED:true}") boolean rerank,
      @Value("${spring.ai.ollama.embedding.options.model:qwen3-embedding:0.6b}") String model) {
    this.db = db;
    this.named = new NamedParameterJdbcTemplate(db);
    this.vectors = vectors;
    this.lexical = lexical;
    this.cache = cache;
    this.metrics = metrics;
    this.defaultK = Math.clamp(defaultK, 1, 25);
    this.minScore = minScore;
    this.defaultStrategy = defaultStrategy;
    this.rerank = rerank;
    this.model = model;
  }

  public Result search(Query request) {
    long start = System.nanoTime();
    UUID kb = request.knowledgeBaseId();
    long revision;
    try {
      revision =
          db.queryForObject("select revision from knowledge_bases where id=?", Long.class, kb);
    } catch (EmptyResultDataAccessException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Knowledge base not found");
    }
    String question = request.question().strip().replaceAll("\\s+", " ");
    int k = Objects.requireNonNullElse(request.topK(), defaultK);
    double threshold = Objects.requireNonNullElse(request.threshold(), minScore);
    var strategy = Objects.requireNonNullElse(request.strategy(), defaultStrategy);
    metrics.counter("devmind.retrieval.requests", "strategy", strategy.name()).increment();
    String key =
        RankCache.key(kb, revision, model, strategy, k, threshold, request.documentId(), question);
    Double vectorTime = null;
    var cached = cache.read(key);
    List<Match> matches;
    if (cached.isPresent()) {
      matches = cached.get();
    } else {
      int limit = k * 5;
      List<Match> dense = List.of();
      if (strategy != Strategy.KEYWORD) {
        var result = vectors.search(kb, request.documentId(), question, limit, threshold);
        dense = result.matches();
        vectorTime = result.vectorTimeMs();
      }
      var sparse =
          strategy == Strategy.VECTOR
              ? List.<Match>of()
              : lexical.search(kb, request.documentId(), question, limit);
      var ranked =
          switch (strategy) {
            case VECTOR -> dense;
            case KEYWORD -> sparse;
            case HYBRID -> Ranking.fuse(dense, sparse);
          };
      cache.put(key, ranked);
      matches = ranked;
    }
    List<Source> selected = List.of();
    if (!matches.isEmpty()) {
      Map<UUID, Double> scores = new HashMap<>();
      matches.forEach(m -> scores.put(m.id(), m.score()));
      var sources =
          named.query(
              """
              select c.*, d.original_filename,d.source_url from document_chunks c join documents d on d.id=c.document_id
              where d.status='INDEXED' and d.knowledge_base_id=:kb and c.id in (:ids)
              """,
              Map.of("kb", kb, "ids", scores.keySet()),
              (rs, n) ->
                  new Source(
                      rs.getObject("id", UUID.class),
                      rs.getObject("document_id", UUID.class),
                      rs.getString("original_filename"),
                      rs.getInt("chunk_index"),
                      rs.getObject("page_number", Integer.class),
                      rs.getString("source_url"),
                      rs.getString("content"),
                      scores.get(rs.getObject("id", UUID.class)),
                      rs.getObject("line_start", Integer.class),
                      rs.getObject("line_end", Integer.class),
                      rs.getString("heading")));
      var terms = Ranking.terms(question);
      double best = Math.max(matches.getFirst().score(), 0.000001);
      selected =
          sources.stream()
              .map(
                  s ->
                      rerank
                          ? s.withScore(Ranking.rerank(s.score() / best, terms, s.content()))
                          : s)
              .sorted(
                  Comparator.comparingDouble(Source::score)
                      .reversed()
                      .thenComparing(Source::chunkId))
              .limit(k)
              .toList();
    }
    return new Result(
        selected, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), vectorTime);
  }
}

@RestController
class SearchController {
  private final RetrievalService retrieval;

  SearchController(RetrievalService retrieval) {
    this.retrieval = retrieval;
  }

  @PostMapping("/api/search")
  RetrievalService.Result search(@Valid @RequestBody RetrievalService.Query query) {
    return retrieval.search(query);
  }
}
