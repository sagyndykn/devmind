package com.devmind.chat;

import com.devmind.retrieval.RetrievalService.Source;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class ChatStore {
  public record Session(
      UUID id, UUID knowledgeBaseId, String title, Instant createdAt, Instant updatedAt) {}

  public record Message(
      UUID id, String role, String content, Instant createdAt, List<Source> sources) {}

  record History(String role, String content, long sequence) {}

  private final JdbcTemplate db;
  private final ObjectMapper json;

  ChatStore(JdbcTemplate db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  public Session create(UUID kb, String title) {
    UUID id = UUID.randomUUID();
    int n =
        db.update(
            "insert into chat_sessions(id,knowledge_base_id,title) select ?,id,? from"
                + " knowledge_bases where id=?",
            id,
            title,
            kb);
    if (n == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Knowledge base not found");
    return session(id);
  }

  private static Session session(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
    return new Session(
        rs.getObject("id", UUID.class),
        rs.getObject("knowledge_base_id", UUID.class),
        rs.getString("title"),
        rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("updated_at").toInstant());
  }

  public Session session(UUID id) {
    try {
      return db.queryForObject("select * from chat_sessions where id=?", ChatStore::session, id);
    } catch (EmptyResultDataAccessException missing) {
      throw missing();
    }
  }

  public List<Session> list(UUID kb, int limit, int offset) {
    return db.query(
        "select * from chat_sessions where knowledge_base_id=? order by updated_at desc,id limit ?"
            + " offset ?",
        ChatStore::session,
        kb,
        limit,
        offset);
  }

  public Session rename(UUID id, String title) {
    if (db.update("update chat_sessions set title=?,updated_at=now() where id=?", title, id) == 0)
      throw missing();
    return session(id);
  }

  public void delete(UUID id) {
    if (db.update("delete from chat_sessions where id=?", id) == 0) throw missing();
  }

  private static ResponseStatusException missing() {
    return new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat session not found");
  }

  List<History> history(UUID session) {
    return db.query(
            "select role,left(content,800),sequence from chat_messages where session_id=? order by"
                + " sequence desc limit 6",
            (rs, n) -> new History(rs.getString(1), rs.getString(2), rs.getLong(3)),
            session)
        .reversed();
  }

  public List<Message> messages(UUID session, int limit, int offset) {
    session(session);
    return db.query(
        """
        select m.*, coalesce((select jsonb_agg(s.source order by citation) from message_sources s where s.message_id=m.id),'[]') as sources
        from chat_messages m where session_id=? order by sequence limit ? offset ?
        """,
        (rs, n) -> {
          try {
            return new Message(
                rs.getObject("id", UUID.class),
                rs.getString("role"),
                rs.getString("content"),
                rs.getTimestamp("created_at").toInstant(),
                List.of(json.readValue(rs.getString("sources"), Source[].class)));
          } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Unreadable message source");
          }
        },
        session,
        limit,
        offset);
  }

  @Transactional
  public void finish(
      Session session,
      long expectedSequence,
      String question,
      String answer,
      List<Source> sources) {
    int changed = db.update("update chat_sessions set updated_at=now() where id=?", session.id());
    if (changed == 0) throw missing();
    long current =
        db.queryForObject(
            "select coalesce(max(sequence),0) from chat_messages where session_id=?",
            Long.class,
            session.id());
    if (current != expectedSequence)
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Conversation changed. Resubmit the question.");
    if (!sources.isEmpty()) {
      var ids = sources.stream().map(Source::chunkId).toList();
      var active =
          new NamedParameterJdbcTemplate(db)
              .queryForList(
                  """
                  select c.id from document_chunks c join documents d on d.id=c.document_id
                  where d.knowledge_base_id=:kb and d.status='INDEXED' and c.id in (:ids) for share of c,d
                  """,
                  Map.of("kb", session.knowledgeBaseId(), "ids", ids),
                  UUID.class);
      if (active.size() != ids.size())
        throw new ResponseStatusException(
            HttpStatus.CONFLICT, "Sources changed. Resubmit the question.");
    }
    insert(session.id(), "user", question);
    UUID message = insert(session.id(), "assistant", answer);
    for (int i = 0; i < sources.size(); i++) {
      try {
        db.update(
            "insert into message_sources(id,message_id,citation,source) values (?,?,?,cast(? as"
                + " jsonb))",
            UUID.randomUUID(),
            message,
            i + 1,
            json.writeValueAsString(sources.get(i)));
      } catch (JsonProcessingException invalid) {
        throw new IllegalStateException("Cannot encode source");
      }
    }
  }

  private UUID insert(UUID session, String role, String text) {
    UUID id = UUID.randomUUID();
    db.update(
        "insert into chat_messages(id,session_id,role,content) values (?,?,?,?)",
        id,
        session,
        role,
        text);
    return id;
  }
}
