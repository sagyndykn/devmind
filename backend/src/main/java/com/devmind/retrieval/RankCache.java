package com.devmind.retrieval;

import com.devmind.embedding.VectorIndex.Match;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class RankCache {
  private final StringRedisTemplate redis;
  private final MeterRegistry metrics;
  private final boolean enabled;
  private final Duration ttl;

  RankCache(
      StringRedisTemplate redis,
      MeterRegistry metrics,
      @Value("${CACHE_ENABLED:true}") boolean enabled,
      @Value("${CACHE_TTL_SECONDS:300}") long seconds) {
    this.redis = redis;
    this.metrics = metrics;
    this.enabled = enabled;
    ttl = Duration.ofSeconds(seconds);
  }

  static String key(Object... parts) {
    try {
      var bytes = Arrays.deepToString(parts).getBytes(StandardCharsets.UTF_8);
      return "devmind:rank:v1:"
          + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  Optional<List<Match>> read(String key) {
    if (!enabled) return Optional.empty();
    try {
      var data = redis.opsForValue().get(key);
      if (data != null) {
        var hits =
            data.lines()
                .map(line -> line.split(" "))
                .map(p -> new Match(UUID.fromString(p[0]), Double.parseDouble(p[1])))
                .toList();
        metrics.counter("devmind.cache.hits").increment();
        return Optional.of(hits);
      }
    } catch (RuntimeException unavailable) {
      metrics.counter("devmind.cache.errors").increment();
    }
    metrics.counter("devmind.cache.misses").increment();
    return Optional.empty();
  }

  void put(String key, List<Match> matches) {
    if (!enabled) return;
    try {
      redis
          .opsForValue()
          .set(
              key,
              matches.stream().map(m -> m.id() + " " + m.score()).collect(Collectors.joining("\n")),
              ttl);
    } catch (RuntimeException unavailable) {
      metrics.counter("devmind.cache.errors").increment();
    }
  }
}
