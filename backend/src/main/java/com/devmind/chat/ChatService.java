package com.devmind.chat;

import com.devmind.retrieval.RetrievalService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Service
public class ChatService {
  public record Question(
      @NotBlank @Size(max = 4000) String question,
      @Min(1) @Max(25) Integer topK,
      RetrievalService.Strategy strategy) {}

  public record Answer(
      String answer,
      List<RetrievalService.Source> sources,
      long retrievalTimeMs,
      long totalTimeMs) {}

  private final ChatStore store;
  private final RetrievalService retrieval;
  private final ChatClient model;
  private final ObjectMapper json;
  private final MeterRegistry metrics;
  private final int budget;
  private final Duration timeout;
  private final Semaphore capacity;
  private final String instructions;

  public ChatService(
      ChatStore store,
      RetrievalService retrieval,
      ChatClient.Builder model,
      ObjectMapper json,
      MeterRegistry metrics,
      @Value("${CONTEXT_CHAR_LIMIT:6000}") int budget,
      @Value("${MODEL_TIMEOUT_SECONDS:120}") long timeout,
      @Value("classpath:prompts/grounded.txt") Resource prompt,
      @Value("${CHAT_CONCURRENCY:2}") int concurrency)
      throws IOException {
    this.store = store;
    this.retrieval = retrieval;
    this.model = model.build();
    this.json = json;
    this.metrics = metrics;
    this.budget = Math.clamp(budget, 256, 50000);
    this.timeout = Duration.ofSeconds(timeout);
    this.capacity = new Semaphore(Math.clamp(concurrency, 1, 32));
    this.instructions = prompt.getContentAsString(StandardCharsets.UTF_8);
  }

  private static ServerSentEvent<Object> event(String name, Object data) {
    return ServerSentEvent.builder(data).event(name).build();
  }

  public Flux<ServerSentEvent<Object>> stream(UUID sessionId, Question question) {
    return generate(sessionId, question)
        .onErrorResume(error -> Flux.just(event("error", Map.of("detail", detail(error)))));
  }

  public Answer answer(UUID sessionId, Question question) {
    return generate(sessionId, question)
        .filter(e -> "done".equals(e.event()))
        .map(e -> (Answer) e.data())
        .single()
        .block();
  }

  private Flux<ServerSentEvent<Object>> generate(UUID sessionId, Question question) {
    return Flux.using(
        () -> {
          if (!capacity.tryAcquire())
            throw new ResponseStatusException(
                HttpStatus.TOO_MANY_REQUESTS, "Generation capacity is busy. Retry shortly.");
          return capacity;
        },
        ignored -> turn(sessionId, question),
        Semaphore::release);
  }

  private Flux<ServerSentEvent<Object>> turn(UUID sessionId, Question question) {
    return Flux.defer(
            () -> {
              long start = System.nanoTime();
              var session = store.session(sessionId);
              var history = store.history(sessionId);
              long sequence = history.isEmpty() ? 0 : history.getLast().sequence();
              String query = question.question();
              if (!history.isEmpty()
                  && query.matches("(?is).*(?:\\b(?:it|this|that|those|they|them|its)\\b).*")) {
                String previous =
                    history.reversed().stream()
                        .filter(entry -> "user".equals(entry.role()))
                        .map(ChatStore.History::content)
                        .findFirst()
                        .orElse("");
                query = query + " " + previous;
              }
              var result =
                  retrieval.search(
                      new RetrievalService.Query(
                          session.knowledgeBaseId(),
                          query,
                          question.topK(),
                          question.strategy(),
                          null,
                          null));
              var sources = Grounding.bound(result.sources(), budget);
              var answer = new StringBuilder();
              Flux<String> tokens;
              if (sources.isEmpty()) {
                tokens = Flux.just(Grounding.INSUFFICIENT);
              } else {
                var messages = new ArrayList<Message>();
                messages.add(new SystemMessage(instructions));
                for (var entry : history) {
                  messages.add(
                      "user".equals(entry.role())
                          ? new UserMessage(entry.content())
                          : new AssistantMessage(entry.content()));
                }
                var excerpts = new ArrayList<Map<String, Object>>();
                for (int i = 0; i < sources.size(); i++)
                  excerpts.add(Map.of("source", i + 1, "excerpt", sources.get(i).content()));
                try {
                  messages.add(
                      new UserMessage(
                          json.writeValueAsString(
                              Map.of("excerpts", excerpts, "question", question.question()))));
                } catch (JsonProcessingException invalid) {
                  throw new IllegalStateException("Cannot construct prompt");
                }
                var visible = new Grounding.VisibleText();
                var decoder = new AnswerDecoder();
                long modelStart = System.nanoTime();
                var options =
                    OllamaChatOptions.builder()
                        .disableThinking()
                        .format(AnswerDecoder.SCHEMA)
                        .build();
                tokens =
                    model.prompt(new Prompt(messages, options)).stream()
                        .content()
                        .map(t -> visible.append(decoder.append(t), false))
                        .concatWith(
                            Mono.fromSupplier(
                                () -> {
                                  decoder.finish();
                                  return visible.append("", true);
                                }))
                        .filter(t -> !t.isEmpty())
                        .doFinally(
                            signal ->
                                metrics
                                    .timer("devmind.llm.duration")
                                    .record(System.nanoTime() - modelStart, TimeUnit.NANOSECONDS))
                        .onErrorMap(
                            error -> !(error instanceof ResponseStatusException),
                            error ->
                                new ResponseStatusException(
                                    HttpStatus.SERVICE_UNAVAILABLE,
                                    "Ollama chat model unavailable. Check the configured model and"
                                        + " service."));
              }
              var partial =
                  tokens.map(
                      token -> {
                        if (answer.length() + token.length() > 100000)
                          throw new ResponseStatusException(
                              HttpStatus.BAD_GATEWAY, "Model output exceeded the response limit");
                        answer.append(token);
                        return event("token", Map.of("text", token));
                      });
              var completion =
                  Mono.fromCallable(
                          () -> {
                            String validated =
                                Grounding.validate(answer.toString(), sources.size());
                            var finalSources =
                                validated.equals(Grounding.INSUFFICIENT)
                                    ? List.<RetrievalService.Source>of()
                                    : sources;
                            store.finish(
                                session, sequence, question.question(), validated, finalSources);
                            return event(
                                "done",
                                new Answer(
                                    validated,
                                    finalSources,
                                    result.retrievalTimeMs(),
                                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)));
                          })
                      .subscribeOn(Schedulers.boundedElastic());
              return Flux.concat(Mono.just(event("sources", sources)), partial, completion);
            })
        .subscribeOn(Schedulers.boundedElastic())
        .takeUntilOther(
            Mono.delay(timeout)
                .flatMap(
                    ignored ->
                        Mono.error(
                            new ResponseStatusException(
                                HttpStatus.GATEWAY_TIMEOUT, "Generation timed out"))));
  }

  private static String detail(Throwable error) {
    return error instanceof ResponseStatusException status && status.getReason() != null
        ? status.getReason()
        : "The request failed. Check dependency health.";
  }
}
