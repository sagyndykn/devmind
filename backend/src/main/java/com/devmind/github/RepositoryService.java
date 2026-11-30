package com.devmind.github;

import com.devmind.document.DocumentService;
import jakarta.annotation.PostConstruct;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class RepositoryService {
  record Repository(
      UUID id,
      String url,
      String branch,
      String status,
      String lastCommitSha,
      String errorMessage) {}

  record Indexed(UUID id, String blob, String status) {}

  private static final RowMapper<Repository> ROW =
      (r, n) ->
          new Repository(
              r.getObject("id", UUID.class),
              r.getString("url"),
              r.getString("branch"),
              r.getString("status"),
              r.getString("last_commit_sha"),
              r.getString("error_message"));
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final DocumentService documents;
  private final GitHubClient github;
  private final long duration;

  RepositoryService(
      JdbcTemplate db,
      TransactionTemplate tx,
      DocumentService documents,
      GitHubClient github,
      @Value("${devmind.github.max-seconds:180}") long duration) {
    this.db = db;
    this.tx = tx;
    this.documents = documents;
    this.github = github;
    this.duration = duration;
  }

  @PostConstruct
  void recover() {
    // Imports run in the single local application process. Uncommitted changes roll back on
    // restart.
    db.update("update github_repositories set status='QUEUED' where status='FETCHING'");
  }

  Repository create(UUID kb, String url, String branch, boolean authorized) {
    if (!authorized)
      throw new IllegalArgumentException("Confirm permission to index this repository.");
    String normalized = "https://github.com/" + ImportPolicy.slug(url).toLowerCase(Locale.ROOT);
    UUID id = UUID.randomUUID();
    db.update(
        "insert into github_repositories(id,knowledge_base_id,url,branch,status)"
            + " values(?,?,?,?,'QUEUED')",
        id,
        kb,
        normalized,
        ImportPolicy.branch(branch));
    return get(id);
  }

  List<Repository> list(UUID kb, int limit, int offset) {
    return db.query(
        "select * from github_repositories where knowledge_base_id=? order by updated_at desc,id"
            + " limit ? offset ?",
        ROW,
        kb,
        limit,
        offset);
  }

  Repository sync(UUID id) {
    db.update(
        "update github_repositories set status='QUEUED',error_message=null,updated_at=now() where"
            + " id=? and status in ('FAILED','SYNCED')",
        id);
    return get(id);
  }

  void delete(UUID id) {
    tx.executeWithoutResult(
        t -> {
          if (db.queryForList(
                  "select id from github_repositories where id=? for update", UUID.class, id)
              .isEmpty()) throw missing();
          for (UUID doc :
              db.queryForList(
                  "select id from documents where repository_id=? order by id", UUID.class, id))
            documents.delete(doc);
          db.update("delete from github_repositories where id=?", id);
        });
  }

  private Repository get(UUID id) {
    return db.query("select * from github_repositories where id=?", ROW, id).stream()
        .findFirst()
        .orElseThrow(RepositoryService::missing);
  }

  private static ResponseStatusException missing() {
    return new ResponseStatusException(HttpStatus.NOT_FOUND, "Repository not found.");
  }

  @Scheduled(fixedDelayString = "${devmind.github.poll-ms:2000}", scheduler = "repositoryScheduler")
  void poll() {
    db.update(
        """
        update github_repositories r set status='FAILED',error_message='An imported document failed indexing. Sync to retry.',updated_at=now()
        where status='INDEXING' and exists (select 1 from documents d where d.repository_id=r.id and d.status='FAILED')
        """);
    db.update(
        """
        update github_repositories r set status='SYNCED',last_commit_sha=pending_commit_sha,pending_commit_sha=null,updated_at=now()
        where status='INDEXING' and not exists (select 1 from documents d where d.repository_id=r.id and d.status <> 'INDEXED')
        """);
    var rows =
        db.query(
            "select * from github_repositories where status='QUEUED' order by updated_at,id limit"
                + " 1",
            ROW);
    if (rows.isEmpty()) return;
    Repository repo = rows.getFirst();
    if (db.update(
            "update github_repositories set status='FETCHING',updated_at=now() where id=? and"
                + " status='QUEUED'",
            repo.id())
        != 1) return;
    try {
      fetch(repo);
    } catch (Exception ex) {
      String error =
          ex instanceof DataIntegrityViolationException
              ? "Import conflicts with another document of the same content."
              : ex instanceof IllegalArgumentException
                  ? ex.getMessage()
                  : "Repository import failed. Check GitHub availability and retry.";
      db.update(
          "update github_repositories set status='FAILED',error_message=?,updated_at=now() where"
              + " id=? and status='FETCHING'",
          error,
          repo.id());
    }
  }

  private Map<String, Indexed> indexed(UUID id) {
    Map<String, Indexed> index = new HashMap<>();
    db.query(
        "select id,source_path,blob_sha,status from documents where repository_id=?",
        r -> {
          index.put(
              r.getString(2),
              new Indexed(r.getObject(1, UUID.class), r.getString(3), r.getString(4)));
        },
        id);
    return index;
  }

  private void fetch(Repository repo) throws Exception {
    Instant deadline = Instant.now().plusSeconds(duration);
    String slug = ImportPolicy.slug(repo.url());
    var snapshot = github.snapshot(slug, repo.branch(), deadline);
    Map<String, Indexed> existing = indexed(repo.id());
    Map<String, byte[]> additions = new HashMap<>();
    Set<String> keep = new HashSet<>();
    // One indexed document per blob; the path manifest retains all aliases.
    Map<String, GitHubClient.Entry> canonical = new LinkedHashMap<>();
    snapshot.entries().stream()
        .sorted(Comparator.comparing(GitHubClient.Entry::path))
        .forEach(entry -> canonical.putIfAbsent(entry.sha(), entry));
    for (var entry : canonical.values()) {
      var before = existing.get(entry.path());
      if (before != null && entry.sha().equals(before.blob())) {
        keep.add(entry.path());
        continue;
      }
      byte[] bytes = github.blob(slug, entry, deadline);
      if (ImportPolicy.safeContent(bytes)) additions.put(entry.path(), bytes);
    }
    tx.executeWithoutResult(
        t -> {
          var bases =
              db.queryForList(
                  "select knowledge_base_id from github_repositories where id=? and"
                      + " status='FETCHING' for update",
                  UUID.class,
                  repo.id());
          if (bases.isEmpty()) return;
          if (!indexed(repo.id()).keySet().equals(existing.keySet()))
            throw new IllegalArgumentException("Documents changed during sync. Retry the import.");
          for (var file : existing.entrySet()) {
            if (!keep.contains(file.getKey())) documents.delete(file.getValue().id());
            else if ("FAILED".equals(file.getValue().status()))
              documents.retry(file.getValue().id());
          }
          Map<String, UUID> blobDocuments = new HashMap<>();
          for (var entry : canonical.values()) {
            byte[] bytes = additions.get(entry.path());
            if (bytes != null) {
              UUID id =
                  documents.importFile(
                      bases.getFirst(),
                      repo.id(),
                      entry.path(),
                      entry.sha(),
                      GitHubClient.link(slug, snapshot.commit(), entry.path()),
                      bytes);
              blobDocuments.put(entry.sha(), id);
            } else if (keep.contains(entry.path())) {
              blobDocuments.put(entry.sha(), existing.get(entry.path()).id());
            }
          }
          db.update("delete from repository_paths where repository_id=?", repo.id());
          var paths =
              snapshot.entries().stream()
                  .filter(entry -> blobDocuments.containsKey(entry.sha()))
                  .toList();
          db.batchUpdate(
              "insert into repository_paths(repository_id,source_path,document_id,source_url)"
                  + " values(?,?,?,?)",
              paths,
              100,
              (ps, entry) -> {
                ps.setObject(1, repo.id());
                ps.setString(2, entry.path());
                ps.setObject(3, blobDocuments.get(entry.sha()));
                ps.setString(4, GitHubClient.link(slug, snapshot.commit(), entry.path()));
              });
          db.update(
              "update github_repositories set"
                  + " status='INDEXING',pending_commit_sha=?,updated_at=now() where id=?",
              snapshot.commit(),
              repo.id());
        });
  }
}
