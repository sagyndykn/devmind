package com.devmind.document;

import jakarta.validation.constraints.*;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
class DocumentController {
  private final DocumentService service;
  private final JdbcTemplate db;

  DocumentController(DocumentService service, JdbcTemplate db) {
    this.service = service;
    this.db = db;
  }

  public record View(
      UUID id,
      UUID knowledgeBaseId,
      String originalFilename,
      String contentType,
      long fileSize,
      String checksum,
      String status,
      int chunkCount,
      String sourceType,
      String sourceUrl,
      String errorMessage,
      Instant createdAt,
      Instant updatedAt,
      Instant indexedAt) {}

  public record Chunk(
      UUID id,
      int chunkIndex,
      Integer pageNumber,
      String heading,
      Integer lineStart,
      Integer lineEnd,
      String content) {}

  private final RowMapper<View> mapper = DataClassRowMapper.newInstance(View.class);

  @PostMapping(value = "/knowledge-bases/{id}/documents", consumes = "multipart/form-data")
  @ResponseStatus(HttpStatus.ACCEPTED)
  View upload(@PathVariable UUID id, @RequestParam MultipartFile file) throws IOException {
    return get(service.upload(id, file.getOriginalFilename(), file.getBytes()));
  }

  @GetMapping("/knowledge-bases/{id}/documents")
  List<View> list(
      @PathVariable UUID id,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "100") @Min(1) @Max(200) int size) {
    return db.query(
        "select * from documents where knowledge_base_id=? order by created_at desc,id limit ?"
            + " offset ?",
        mapper,
        id,
        size,
        (long) page * size);
  }

  @GetMapping("/documents/{id}")
  View get(@PathVariable UUID id) {
    return db.queryForObject("select * from documents where id=?", mapper, id);
  }

  @DeleteMapping("/documents/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void delete(@PathVariable UUID id) {
    service.delete(id);
  }

  @PostMapping("/documents/{id}/retry")
  @ResponseStatus(HttpStatus.ACCEPTED)
  View retry(@PathVariable UUID id) {
    service.retry(id);
    return get(id);
  }

  @PostMapping("/documents/{id}/reindex")
  @ResponseStatus(HttpStatus.ACCEPTED)
  View reindex(@PathVariable UUID id) {
    service.reindex(id);
    return get(id);
  }

  @GetMapping("/documents/{id}/chunks")
  List<Chunk> chunks(
      @PathVariable UUID id,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
    return db.query(
        """
        select c.* from document_chunks c join documents d on c.document_id=d.id
        where d.id=? and d.status='INDEXED' order by chunk_index limit ? offset ?
        """,
        DataClassRowMapper.newInstance(Chunk.class),
        id,
        size,
        (long) page * size);
  }
}
