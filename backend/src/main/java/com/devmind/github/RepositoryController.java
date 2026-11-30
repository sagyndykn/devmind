package com.devmind.github;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class RepositoryController {
  record ImportRequest(
      @NotBlank @Size(max = 250) String url,
      @NotBlank @Size(max = 180) String branch,
      boolean authorized) {}

  private final RepositoryService service;

  RepositoryController(RepositoryService service) {
    this.service = service;
  }

  @ExceptionHandler(IllegalArgumentException.class)
  org.springframework.http.ProblemDetail invalid(IllegalArgumentException ex) {
    return org.springframework.http.ProblemDetail.forStatusAndDetail(
        HttpStatus.BAD_REQUEST, ex.getMessage());
  }

  @PostMapping("/knowledge-bases/{id}/repositories")
  @ResponseStatus(HttpStatus.ACCEPTED)
  RepositoryService.Repository create(
      @PathVariable UUID id, @Valid @RequestBody ImportRequest input) {
    return service.create(id, input.url(), input.branch(), input.authorized());
  }

  @GetMapping("/knowledge-bases/{id}/repositories")
  List<RepositoryService.Repository> list(
      @PathVariable UUID id,
      @RequestParam(defaultValue = "100") @Min(1) @Max(250) int limit,
      @RequestParam(defaultValue = "0") @Min(0) int offset) {
    return service.list(id, limit, offset);
  }

  @PostMapping("/repositories/{id}/sync")
  @ResponseStatus(HttpStatus.ACCEPTED)
  RepositoryService.Repository sync(@PathVariable UUID id) {
    return service.sync(id);
  }

  @DeleteMapping("/repositories/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void delete(@PathVariable UUID id) {
    service.delete(id);
  }
}
