package com.devmind.knowledgebase;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface KnowledgeBases extends JpaRepository<KnowledgeBase, UUID> {}
