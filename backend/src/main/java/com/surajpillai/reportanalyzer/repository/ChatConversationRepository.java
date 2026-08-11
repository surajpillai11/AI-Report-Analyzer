package com.surajpillai.reportanalyzer.repository;

import com.surajpillai.reportanalyzer.domain.ChatConversation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ChatConversationRepository extends JpaRepository<ChatConversation, String> {

    Optional<ChatConversation> findByIdAndOwnerId(String id, String ownerId);

    List<ChatConversation> findByOwnerIdOrderByLastMessageAtDesc(String ownerId);
}
