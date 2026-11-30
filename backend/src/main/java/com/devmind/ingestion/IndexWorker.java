package com.devmind.ingestion;

import com.devmind.document.PayloadStore;
import com.devmind.embedding.VectorIndex;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.slf4j.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnProperty(name = "devmind.worker.enabled", matchIfMissing = true)
public class IndexWorker {
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final PayloadStore payloads;
  private final TextExtractor extractor;
  private final TokenChunker chunker;
  private final VectorIndex vectors;
  private final MeterRegistry meters;
  private static final Logger log = LoggerFactory.getLogger(IndexWorker.class);

  record Job(UUID documentId, String operation, long generation, int attempts) {}

  record Metadata(
      UUID knowledgeBaseId,
      String originalFilename,
      String contentType,
      String sourceType,
      String sourceUrl) {}

  IndexWorker(
      JdbcTemplate db,
      TransactionTemplate tx,
      PayloadStore payloads,
      TextExtractor extractor,
      TokenChunker chunker,
      VectorIndex vectors,
      MeterRegistry meters) {
    this.db = db;
    this.tx = tx;
    this.payloads = payloads;
    this.extractor = extractor;
    this.chunker = chunker;
    this.vectors = vectors;
    this.meters = meters;
  }

  // One worker per deployment. All vector mutations pass through this consumer.
  @Scheduled(
      fixedDelayString = "${INDEX_POLL_MS:500}",
      initialDelayString = "${INDEX_INITIAL_DELAY_MS:1000}")
  public void tick() {
    var due =
        db.query(
            "select * from indexing_jobs where available_at<=now() order by available_at,id limit"
                + " 1",
            DataClassRowMapper.newInstance(Job.class));
    if (due.isEmpty()) return;
    var job = due.getFirst();
    long start = System.nanoTime();
    try {
      if ("DELETE".equals(job.operation())) {
        vectors.delete(job.documentId());
        payloads.remove(job.documentId());
        finish(job);
      } else index(job);
    } catch (Exception ex) {
      failed(job, ex);
    } finally {
      meters.timer("devmind.index.duration").record(Duration.ofNanos(System.nanoTime() - start));
    }
  }

  private void index(Job job) throws Exception {
    UUID id = job.documentId();
    if (db.update(
            "update documents set status='PROCESSING',updated_at=now() where id=? and generation=?",
            id,
            job.generation())
        == 0) return;
    Metadata doc =
        db.queryForObject(
            "select * from documents where id=?",
            DataClassRowMapper.newInstance(Metadata.class),
            id);
    var parts = chunker.split(extractor.extract(doc.contentType(), payloads.read(id)));
    var pieces = new ArrayList<VectorIndex.Piece>();
    for (int i = 0; i < parts.size(); i++) {
      var part = parts.get(i);
      var point = UUID.nameUUIDFromBytes((id + "/" + i).getBytes(StandardCharsets.UTF_8));
      pieces.add(new VectorIndex.Piece(point, i, part.page(), part.content()));
    }
    vectors.delete(id);
    for (int i = 0; i < pieces.size(); i += 16) {
      if (!current(job)) return;
      vectors.upsert(
          doc.knowledgeBaseId(),
          id,
          doc.originalFilename(),
          doc.sourceType(),
          doc.sourceUrl(),
          pieces.subList(i, Math.min(pieces.size(), i + 16)));
    }
    tx.executeWithoutResult(
        status -> {
          if (db.update(
                  """
                  update documents set status='INDEXED',indexed_at=now(),updated_at=now(),chunk_count=?,error_message=null
                  where id=? and generation=?
                  """,
                  parts.size(),
                  id,
                  job.generation())
              == 0) return;
          db.update("delete from document_chunks where document_id=?", id);
          db.batchUpdate(
              """
              insert into document_chunks(id,document_id,knowledge_base_id,chunk_index,page_number,heading,line_start,line_end,content)
              values(?,?,?,?,?,?,?,?,?)
              """,
              pieces,
              128,
              (ps, piece) -> {
                var part = parts.get(piece.chunkIndex());
                Object[] values = {
                  piece.id(),
                  id,
                  doc.knowledgeBaseId(),
                  piece.chunkIndex(),
                  part.page(),
                  part.heading(),
                  part.lineStart(),
                  part.lineEnd(),
                  part.content()
                };
                for (int j = 0; j < values.length; j++) ps.setObject(j + 1, values[j]);
              });
          db.update(
              "update knowledge_bases set revision=revision+1,updated_at=now() where id=?",
              doc.knowledgeBaseId());
          finish(job);
        });
    meters.counter("devmind.index.success").increment();
    meters.counter("devmind.index.chunks").increment(parts.size());
  }

  private boolean current(Job job) {
    return Boolean.TRUE.equals(
        db.queryForObject(
            "select exists(select 1 from documents where id=? and generation=?)",
            Boolean.class,
            job.documentId(),
            job.generation()));
  }

  private void finish(Job job) {
    db.update(
        "delete from indexing_jobs where document_id=? and generation=?",
        job.documentId(),
        job.generation());
  }

  private void failed(Job job, Exception ex) {
    log.warn(
        "Index job {} generation {} attempt {} failed ({})",
        job.documentId(),
        job.generation(),
        job.attempts() + 1,
        ex.getClass().getSimpleName());
    tx.executeWithoutResult(
        status -> {
          if (job.attempts() >= 3 && job.operation().equals("INDEX")) {
            db.update(
                """
                update documents set status='FAILED',error_message=?,updated_at=now() where id=? and generation=?
                """,
                "Indexing failed. Check document readability and model or vector service health,"
                    + " then retry.",
                job.documentId(),
                job.generation());
            finish(job);
            meters.counter("devmind.index.failed").increment();
          } else {
            db.update(
                """
                update indexing_jobs set attempts=attempts+1,available_at=now()+make_interval(secs=>?)
                where document_id=? and generation=?
                """,
                1 << Math.min(job.attempts() + 1, 8),
                job.documentId(),
                job.generation());
          }
        });
  }
}
