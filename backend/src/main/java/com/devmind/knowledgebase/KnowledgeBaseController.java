package com.devmind.knowledgebase;

import com.devmind.common.ApiErrors;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/knowledge-bases")
class KnowledgeBaseController {
  private final KnowledgeBases bases;
  private final JdbcTemplate db;

  KnowledgeBaseController(KnowledgeBases bases, JdbcTemplate db) {
    this.bases = bases;
    this.db = db;
  }

  record Create(@NotBlank @Size(max = 120) String name, @Size(max = 2000) String description) {}

  record Edit(@Size(min = 1, max = 120) String name, @Size(max = 2000) String description) {}

  public record View(
      UUID id,
      String name,
      String description,
      Instant createdAt,
      Instant updatedAt,
      long documentCount,
      long chunkCount) {}

  private static final String SELECT =
      """
      select k.id,k.name,k.description,k.created_at,k.updated_at,count(d.id) document_count,
        coalesce(sum(d.chunk_count) filter(where d.status='INDEXED'),0) chunk_count
      from knowledge_bases k left join documents d on d.knowledge_base_id=k.id
      """;
  private final RowMapper<View> mapper = DataClassRowMapper.newInstance(View.class);

  @GetMapping
  List<View> list(
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "100") @Min(1) @Max(200) int size) {
    return db.query(
        SELECT + " group by k.id order by k.created_at,k.id limit ? offset ?",
        mapper,
        size,
        (long) page * size);
  }

  @GetMapping("/{id}")
  View get(@PathVariable UUID id) {
    return db.queryForObject(SELECT + " where k.id=? group by k.id", mapper, id);
  }

  @PostMapping
  @Transactional
  @ResponseStatus(HttpStatus.CREATED)
  View create(@Valid @RequestBody Create input) {
    var k =
        bases.saveAndFlush(
            new KnowledgeBase(input.name().strip(), Objects.toString(input.description(), "")));
    return get(k.id);
  }

  @PatchMapping("/{id}")
  @Transactional
  View edit(@PathVariable UUID id, @Valid @RequestBody Edit input) {
    var k = bases.findById(id).orElseThrow(ApiErrors::missing);
    if (input.name() != null) {
      if (input.name().isBlank()) throw ApiErrors.invalid("Enter a knowledge base name.");
      k.name = input.name().strip();
    }
    if (input.description() != null) k.description = input.description();
    k.updatedAt = Instant.now();
    bases.flush();
    return get(id);
  }

  @DeleteMapping("/{id}")
  @Transactional
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void delete(@PathVariable UUID id) {
    if (db.update("delete from knowledge_bases where id=?", id) == 0) throw ApiErrors.missing();
  }
}
