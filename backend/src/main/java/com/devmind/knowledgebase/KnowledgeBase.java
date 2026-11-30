package com.devmind.knowledgebase;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "knowledge_bases")
class KnowledgeBase {
  @Id UUID id;
  String name;
  String description;
  @Version Long version;
  Instant createdAt;
  Instant updatedAt;

  protected KnowledgeBase() {}

  KnowledgeBase(String name, String description) {
    this.id = UUID.randomUUID();
    this.name = name;
    this.description = description;
    this.createdAt = this.updatedAt = Instant.now();
  }
}
