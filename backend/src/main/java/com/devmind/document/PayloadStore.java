package com.devmind.document;

import java.io.*;
import java.nio.file.*;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;

@Component
public class PayloadStore {
  private final Path root;
  private final JdbcTemplate db;

  PayloadStore(JdbcTemplate db, @Value("${STORAGE_DIRECTORY:}") String directory) {
    this.db = db;
    root = directory.isBlank() ? null : Path.of(directory).toAbsolutePath().normalize();
  }

  void save(UUID id, byte[] bytes) {
    if (root == null) {
      db.update("insert into document_payloads(document_id,bytes) values(?,?)", id, bytes);
      return;
    }
    try {
      Files.createDirectories(root);
      Files.write(root.resolve(id.toString()), bytes, StandardOpenOption.CREATE_NEW);
    } catch (IOException ex) {
      throw new UncheckedIOException(ex);
    }
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          public void afterCompletion(int status) {
            if (status == STATUS_ROLLED_BACK) remove(id);
          }
        });
    db.update(
        "insert into document_payloads(document_id,storage_key) values(?,?)", id, id.toString());
  }

  public byte[] read(UUID id) {
    return db.queryForObject(
        "select bytes,storage_key from document_payloads where document_id=?",
        (rs, i) -> {
          if (rs.getString(2) == null) return rs.getBytes(1);
          try {
            return Files.readAllBytes(root.resolve(id.toString()));
          } catch (IOException ex) {
            throw new UncheckedIOException(ex);
          }
        },
        id);
  }

  public void remove(UUID id) {
    if (root != null)
      try {
        Files.deleteIfExists(root.resolve(id.toString()));
      } catch (IOException ex) {
        throw new UncheckedIOException(ex);
      }
  }
}
