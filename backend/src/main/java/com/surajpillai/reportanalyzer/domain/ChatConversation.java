package com.surajpillai.reportanalyzer.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Ownership and metadata wrapper around a conversation.
 *
 * <p>The messages themselves are NOT stored here - they live in Spring AI's JDBC chat
 * memory tables ({@code SPRING_AI_CHAT_MEMORY}), keyed by this entity's id used as the
 * conversation id. This row exists so the API can authorise access to a conversation
 * without trusting a client-supplied conversation id, which is the single most common
 * multi-tenancy hole in RAG chat backends.
 */
@Entity
@Table(name = "chat_conversation", indexes = {
        @Index(name = "ix_conversation_owner", columnList = "owner_id"),
        @Index(name = "ix_conversation_document", columnList = "document_id")
})
public class ChatConversation {

    @Id
    @Column(length = 36, nullable = false, updatable = false)
    private String id;

    @Column(name = "owner_id", length = 36, nullable = false, updatable = false)
    private String ownerId;

    /** Null means "ask across every ready document I own". */
    @Column(name = "document_id", length = 36)
    private String documentId;

    @Column(nullable = false, length = 300)
    private String title;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "last_message_at", nullable = false)
    private Instant lastMessageAt = Instant.now();

    protected ChatConversation() {
    }

    public static ChatConversation create(String ownerId, String documentId, String title) {
        ChatConversation conversation = new ChatConversation();
        conversation.id = UUID.randomUUID().toString();
        conversation.ownerId = ownerId;
        conversation.documentId = documentId;
        conversation.title = (title == null || title.isBlank()) ? "New conversation" : title;
        conversation.createdAt = Instant.now();
        conversation.lastMessageAt = conversation.createdAt;
        return conversation;
    }

    public void touch() {
        this.lastMessageAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public String getDocumentId() {
        return documentId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getLastMessageAt() {
        return lastMessageAt;
    }
}
