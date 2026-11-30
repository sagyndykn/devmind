package com.devmind.document;

import com.devmind.common.ApiErrors;
import java.security.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class DocumentService {
  private final JdbcTemplate db;
  private final PayloadStore payloads;

  public DocumentService(JdbcTemplate db, PayloadStore payloads) {
    this.db = db;
    this.payloads = payloads;
  }

  public UUID upload(UUID kb, String name, byte[] bytes) {
    return create(kb, null, FileValidation.uploadName(name), null, null, bytes);
  }

  public UUID importFile(
      UUID kb, UUID repo, String path, String blobSha, String url, byte[] bytes) {
    return create(kb, Objects.requireNonNull(repo), path, blobSha, url, bytes);
  }

  private UUID create(UUID kb, UUID repo, String name, String sha, String url, byte[] bytes) {
    String type = FileValidation.validate(name, bytes, repo != null);
    db.queryForObject("select id from knowledge_bases where id=? for key share", UUID.class, kb);
    UUID id = UUID.randomUUID();
    String checksum;
    try {
      checksum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
    db.update(
        """
        insert into documents(id,knowledge_base_id,original_filename,content_type,file_size,checksum,source_type,
          source_url,repository_id,source_path,blob_sha,status) values(?,?,?,?,?,?,?,?,?,?,?,'PENDING')
        """,
        id,
        kb,
        name,
        type,
        bytes.length,
        checksum,
        repo == null ? "UPLOAD" : "GITHUB",
        url,
        repo,
        repo == null ? null : name,
        sha);
    payloads.save(id, bytes);
    db.update(
        "insert into indexing_jobs(id,document_id,operation,generation) values(?,?,'INDEX',1)",
        UUID.randomUUID(),
        id);
    return id;
  }

  public void delete(UUID id) {
    if (db.update("delete from documents where id=?", id) == 0) throw ApiErrors.missing();
  }

  public void retry(UUID id) {
    schedule(id, true);
  }

  public void reindex(UUID id) {
    schedule(id, false);
  }

  private void schedule(UUID id, boolean failedOnly) {
    String status =
        db.queryForObject("select status from documents where id=? for update", String.class, id);
    if (failedOnly && !"FAILED".equals(status))
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Retry requires a failed document.");
    db.update(
        "update documents set"
            + " generation=generation+1,status='PENDING',chunk_count=0,indexed_at=null,error_message=null,updated_at=now()"
            + " where id=?",
        id);
    db.update(
        """
        insert into indexing_jobs(id,document_id,operation,generation) select ?,id,'INDEX',generation from documents where id=?
        on conflict(document_id) do update set generation=excluded.generation,available_at=now(),attempts=0
        """,
        UUID.randomUUID(),
        id);
    db.update(
        "update knowledge_bases set revision=revision+1,updated_at=now() where id=(select"
            + " knowledge_base_id from documents where id=?)",
        id);
  }
}
