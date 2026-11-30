package com.devmind.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class GitHubClient {
  record Entry(String path, String sha, int size) {}

  record Snapshot(String commit, List<Entry> entries) {}

  private final HttpClient http =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(8))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();
  private final ObjectMapper json;
  private final int maxFiles;
  private final int maxFileBytes;
  private final int maxBytes;
  private final URI origin;

  @Autowired
  GitHubClient(
      ObjectMapper json,
      @Value("${devmind.github.max-files:150}") int maxFiles,
      @Value("${devmind.github.max-file-bytes:262144}") int maxFileBytes,
      @Value("${devmind.github.max-bytes:8388608}") int maxBytes) {
    this(json, maxFiles, maxFileBytes, maxBytes, URI.create("https://api.github.com"));
  }

  GitHubClient(ObjectMapper json, int maxFiles, int maxFileBytes, int maxBytes, URI origin) {
    this.origin = origin;
    this.json = json;
    this.maxFiles = maxFiles;
    this.maxFileBytes = maxFileBytes;
    this.maxBytes = maxBytes;
  }

  Snapshot snapshot(String slug, String branch, Instant deadline) throws Exception {
    // All request paths originate here. Links returned by the provider are never followed.
    String base = "/repos/" + slug;
    JsonNode meta = json.readTree(get(base, false, 65536, deadline));
    if (meta.path("private").asBoolean(true))
      throw new IllegalArgumentException("Only public repositories are supported.");
    JsonNode commits =
        json.readTree(
            get(base + "/commits?per_page=1&sha=" + encode(branch), false, 262144, deadline));
    String commit = sha(commits.path(0).path("sha"));
    String tree = sha(commits.path(0).path("commit").path("tree").path("sha"));
    JsonNode listing =
        json.readTree(
            get(base + "/git/trees/" + tree + "?recursive=1", false, 4_194_304, deadline));
    if (listing.path("truncated").asBoolean(true) || !listing.path("tree").isArray())
      throw new IllegalArgumentException("GitHub returned an incomplete tree.");
    List<Entry> entries = new ArrayList<>();
    long total = 0;
    for (JsonNode item : listing.path("tree")) {
      String mode = item.path("mode").asText();
      String path = item.path("path").asText();
      if (!Set.of("100644", "100755").contains(mode) || !ImportPolicy.accepts(path)) continue;
      long size = item.path("size").asLong(-1);
      if (size <= 0 || size > maxFileBytes) continue;
      total += size;
      if (entries.size() >= maxFiles || total > maxBytes)
        throw new IllegalArgumentException("Repository exceeds import limits.");
      entries.add(new Entry(path, sha(item.path("sha")), (int) size));
    }
    return new Snapshot(commit, List.copyOf(entries));
  }

  byte[] blob(String slug, Entry entry, Instant deadline) throws Exception {
    byte[] bytes =
        get("/repos/" + slug + "/git/blobs/" + entry.sha(), true, entry.size(), deadline);
    if (bytes.length != entry.size()) throw new IllegalArgumentException("Incomplete GitHub blob.");
    return bytes;
  }

  static String link(String slug, String commit, String path) {
    return "https://github.com/"
        + slug
        + "/blob/"
        + commit
        + "/"
        + encode(path).replace("%2F", "/");
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }

  private static String sha(JsonNode node) {
    String value = node.asText();
    if (!value.matches("[a-f0-9]{40}"))
      throw new IllegalArgumentException("Invalid object identifier from GitHub.");
    return value;
  }

  private byte[] get(String path, boolean raw, int limit, Instant deadline) throws Exception {
    long millis = Math.min(30_000, Duration.between(Instant.now(), deadline).toMillis());
    if (millis <= 0) throw new IllegalArgumentException("Repository import timed out.");
    HttpRequest request =
        HttpRequest.newBuilder(origin.resolve(path))
            .timeout(Duration.ofMillis(millis))
            .header("User-Agent", "DevMind")
            .header(
                "Accept", raw ? "application/vnd.github.raw+json" : "application/vnd.github+json")
            .build();
    var response =
        http.sendAsync(
            request,
            info -> {
              var buffer = new ByteArrayOutputStream();
              return HttpResponse.BodySubscribers.mapping(
                  HttpResponse.BodySubscribers.ofByteArrayConsumer(
                      part ->
                          part.ifPresent(
                              bytes -> {
                                if (bytes.length > limit - buffer.size())
                                  throw new IllegalArgumentException(
                                      "GitHub response exceeds import limit.");
                                buffer.writeBytes(bytes);
                              })),
                  ignored -> buffer.toByteArray());
            });
    try {
      var result = response.get(millis, TimeUnit.MILLISECONDS);
      if (result.statusCode() != 200)
        throw new IllegalArgumentException(
            "GitHub request failed (HTTP " + result.statusCode() + ").");
      return result.body();
    } finally {
      response.cancel(true);
    }
  }
}
