package com.devmind.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.*;
import org.springframework.context.annotation.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class ModelHealth {
  @Bean
  HealthIndicator qdrantHealthIndicator(VectorIndex vectors) {
    return () -> {
      try {
        vectors.init();
        var config = vectors.configuration();
        return Health.up()
            .withDetail("dimensions", config.at("/params/vectors/size").asInt())
            .build();
      } catch (RuntimeException unavailable) {
        return Health.down()
            .withDetail("reason", "Vector collection unavailable or incompatible")
            .build();
      }
    };
  }

  @Bean
  HealthIndicator ollamaHealthIndicator(
      @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String url,
      @Value("${spring.ai.ollama.chat.options.model:qwen3:4b}") String chat,
      @Value("${spring.ai.ollama.embedding.options.model:qwen3-embedding:0.6b}") String embed) {
    var transport = new SimpleClientHttpRequestFactory();
    transport.setReadTimeout(2500);
    transport.setConnectTimeout(1500);
    var client = RestClient.builder().baseUrl(url).requestFactory(transport).build();
    return () -> {
      try {
        var available = new HashSet<String>();
        var tags = client.get().uri("/api/tags").retrieve().body(JsonNode.class);
        tags.path("models").forEach(model -> available.add(model.path("name").asText()));
        boolean ready = available.contains(chat) && available.contains(embed);
        return (ready ? Health.up() : Health.down())
            .withDetail("chatModel", chat)
            .withDetail("embeddingModel", embed)
            .withDetail("chatAvailable", available.contains(chat))
            .withDetail("embeddingAvailable", available.contains(embed))
            .build();
      } catch (RuntimeException unavailable) {
        return Health.down().withDetail("reason", "Ollama unavailable").build();
      }
    };
  }
}
