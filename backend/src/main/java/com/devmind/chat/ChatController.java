package com.devmind.chat;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/chat/sessions")
public class ChatController {
  record Create(@NotNull UUID knowledgeBaseId, @Size(max = 200) String title) {}

  record Rename(@NotBlank @Size(max = 200) String title) {}

  private final ChatStore store;
  private final ChatService chat;

  ChatController(ChatStore store, ChatService chat) {
    this.store = store;
    this.chat = chat;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  ChatStore.Session create(@Valid @RequestBody Create input) {
    return store.create(
        input.knowledgeBaseId(),
        input.title() == null || input.title().isBlank()
            ? "New conversation"
            : input.title().strip());
  }

  @GetMapping
  List<ChatStore.Session> list(
      @RequestParam UUID knowledgeBaseId,
      @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit,
      @RequestParam(defaultValue = "0") @Min(0) int offset) {
    return store.list(knowledgeBaseId, limit, offset);
  }

  @PatchMapping("/{id}")
  ChatStore.Session rename(@PathVariable UUID id, @Valid @RequestBody Rename input) {
    return store.rename(id, input.title().strip());
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void delete(@PathVariable UUID id) {
    store.delete(id);
  }

  @GetMapping("/{id}/messages")
  List<ChatStore.Message> messages(
      @PathVariable UUID id,
      @RequestParam(defaultValue = "200") @Min(1) @Max(500) int limit,
      @RequestParam(defaultValue = "0") @Min(0) int offset) {
    return store.messages(id, limit, offset);
  }

  @PostMapping("/{id}/messages")
  ChatService.Answer answer(
      @PathVariable UUID id, @Valid @RequestBody ChatService.Question question) {
    return chat.answer(id, question);
  }

  @PostMapping(value = "/{id}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  Flux<ServerSentEvent<Object>> stream(
      @PathVariable UUID id, @Valid @RequestBody ChatService.Question question) {
    return chat.stream(id, question);
  }
}
