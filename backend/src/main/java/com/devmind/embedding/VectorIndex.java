package com.devmind.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

@Service
public class VectorIndex {
  static final String PATH = "/collections/devmind_chunks";
  private final EmbeddingModel embeddings;
  private final RestClient client;
  private final MeterRegistry metrics;
  private volatile boolean ready;

  public VectorIndex(
      EmbeddingModel embeddings,
      MeterRegistry metrics,
      @Value("${QDRANT_URL:http://localhost:6333}") String url) {
    this.embeddings = embeddings;
    this.metrics = metrics;
    var transport = new SimpleClientHttpRequestFactory();
    transport.setConnectTimeout(3000);
    transport.setReadTimeout(30000);
    client = RestClient.builder().baseUrl(url).requestFactory(transport).build();
  }

  public record Piece(UUID id, int chunkIndex, Integer pageNumber, String content) {}

  public record Match(UUID id, double score) {}

  @EventListener(ApplicationReadyEvent.class)
  void startup() {
    try {
      init();
    } catch (RuntimeException error) {
      LoggerFactory.getLogger(getClass())
          .warn("Vector index unavailable at startup ({})", error.getClass().getSimpleName());
    }
  }

  public synchronized void init() {
    if (ready) return;
    int dimensions = embed(List.of("embedding dimension check")).getFirst().length;
    JsonNode config;
    try {
      config = configuration();
    } catch (HttpClientErrorException.NotFound missing) {
      client
          .put()
          .uri(PATH)
          .body(
              Map.of(
                  "vectors",
                  Map.of("size", dimensions, "distance", "Cosine"),
                  "hnsw_config",
                  Map.of("m", 16)))
          .retrieve()
          .toBodilessEntity();
      config = configuration();
    }
    JsonNode vectors = config.at("/params/vectors");
    if (vectors.path("size").asInt() != dimensions
        || !"Cosine".equals(vectors.path("distance").asText())
        || config.at("/hnsw_config/m").asInt() <= 0) {
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE,
          "Incompatible vector collection. Check embedding dimensions, cosine distance and HNSW.");
    }
    for (String field : List.of("knowledge_base_id", "document_id")) {
      client
          .put()
          .uri(PATH + "/index?wait=true")
          .body(Map.of("field_name", field, "field_schema", "keyword"))
          .retrieve()
          .toBodilessEntity();
    }
    ready = true;
  }

  public JsonNode configuration() {
    return client.get().uri(PATH).retrieve().body(JsonNode.class).at("/result/config");
  }

  private List<float[]> embed(List<String> texts) {
    try {
      return metrics.timer("devmind.embedding.duration").record(() -> embeddings.embed(texts));
    } catch (RuntimeException e) {
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE,
          "Ollama embedding model unavailable. Check the configured model and service.");
    }
  }

  public void upsert(
      UUID kb,
      UUID document,
      String filename,
      String sourceType,
      String sourceUrl,
      List<Piece> pieces) {
    init();
    for (int start = 0; start < pieces.size(); start += 16) {
      var batch = pieces.subList(start, Math.min(start + 16, pieces.size()));
      var vectors = embed(batch.stream().map(Piece::content).toList());
      if (vectors.size() != batch.size())
        throw new IllegalStateException("Incomplete embedding batch");
      var points = new ArrayList<Map<String, Object>>();
      for (int i = 0; i < batch.size(); i++) {
        var piece = batch.get(i);
        var payload = new LinkedHashMap<String, Object>();
        payload.put("knowledge_base_id", kb);
        payload.put("document_id", document);
        payload.put("file_name", filename);
        payload.put("source_type", sourceType);
        payload.put("source_url", sourceUrl);
        payload.put("chunk_index", piece.chunkIndex());
        payload.put("page_number", piece.pageNumber());
        payload.put("content", piece.content());
        points.add(Map.of("id", piece.id(), "vector", vectors.get(i), "payload", payload));
      }
      client
          .put()
          .uri(PATH + "/points?wait=true")
          .body(Map.of("points", points))
          .retrieve()
          .toBodilessEntity();
    }
  }

  private static Map<String, Object> match(String key, UUID id) {
    return Map.of("key", key, "match", Map.of("value", id.toString()));
  }

  public void delete(UUID document) {
    try {
      client
          .post()
          .uri(PATH + "/points/delete?wait=true")
          .body(Map.of("filter", Map.of("must", List.of(match("document_id", document)))))
          .retrieve()
          .toBodilessEntity();
    } catch (HttpClientErrorException.NotFound ignored) {
      // Deleting before the first collection initialization is already complete.
    }
  }

  public record Search(List<Match> matches, double vectorTimeMs) {}

  public Search search(UUID kb, UUID document, String query, int limit, double threshold) {
    init();
    var vector = embed(List.of(query)).getFirst();
    var filters = new ArrayList<>(List.of(match("knowledge_base_id", kb)));
    if (document != null) filters.add(match("document_id", document));
    var request =
        Map.of(
            "query",
            vector,
            "limit",
            limit,
            "score_threshold",
            threshold,
            "filter",
            Map.of("must", filters));
    long start = System.nanoTime();
    var json =
        metrics
            .timer("devmind.vector.search.duration")
            .record(
                () ->
                    client
                        .post()
                        .uri(PATH + "/points/query")
                        .body(request)
                        .retrieve()
                        .body(JsonNode.class));
    var matches = new ArrayList<Match>();
    for (var point : json.at("/result/points"))
      matches.add(
          new Match(UUID.fromString(point.path("id").asText()), point.path("score").asDouble()));
    return new Search(matches, (System.nanoTime() - start) / 1_000_000.0);
  }
}
