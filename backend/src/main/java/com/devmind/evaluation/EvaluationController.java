package com.devmind.evaluation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/evaluation/results")
class EvaluationController {
  record Metrics(
      @Pattern(regexp = "VECTOR|KEYWORD|HYBRID") @NotNull String strategy,
      @DecimalMin("0") @DecimalMax("1") double recallAt1,
      @DecimalMin("0") @DecimalMax("1") double recallAt3,
      @DecimalMin("0") @DecimalMax("1") double recallAt5,
      @DecimalMin("0") @DecimalMax("1") double precisionAt5,
      @DecimalMin("0") @DecimalMax("1") double mrr,
      @PositiveOrZero double retrievalP50Ms,
      @PositiveOrZero double retrievalP95Ms,
      @PositiveOrZero Double answerP95Ms,
      @DecimalMin("0") @DecimalMax("1") Double citationValidity) {}

  record Submission(
      @Positive int caseCount,
      @Size(min = 1, max = 3) @NotNull List<@NotNull @Valid Metrics> strategies) {}

  record Run(UUID id, Instant createdAt, int caseCount, List<Metrics> strategies) {}

  private final JdbcTemplate db;
  private final ObjectMapper json;

  EvaluationController(JdbcTemplate db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  @GetMapping
  List<Run> results() {
    return db.query(
        "select * from evaluation_runs order by created_at desc limit 20",
        (row, n) -> {
          try {
            return new Run(
                row.getObject("id", UUID.class),
                row.getTimestamp("created_at").toInstant(),
                row.getInt("case_count"),
                json.readValue(row.getString("strategies"), new TypeReference<List<Metrics>>() {}));
          } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid stored evaluation summary.", ex);
          }
        });
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  UUID record(@Valid @RequestBody Submission input) throws JsonProcessingException {
    UUID id = UUID.randomUUID();
    db.update(
        "insert into evaluation_runs(id,case_count,strategies) values(?,?,?::jsonb)",
        id,
        input.caseCount(),
        json.writeValueAsString(input.strategies()));
    return id;
  }
}
