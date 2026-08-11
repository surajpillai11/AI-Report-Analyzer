package com.surajpillai.reportanalyzer.dto;

import com.surajpillai.reportanalyzer.domain.ChatConversation;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

public final class ChatDtos {

    private ChatDtos() {
    }

    public record CreateConversationRequest(
            @Size(max = 36) String documentId,
            @Size(max = 300) String title
    ) {
    }

    public record ConversationResponse(
            String id,
            String documentId,
            String title,
            Instant createdAt,
            Instant lastMessageAt
    ) {
        public static ConversationResponse from(ChatConversation conversation) {
            return new ConversationResponse(
                    conversation.getId(),
                    conversation.getDocumentId(),
                    conversation.getTitle(),
                    conversation.getCreatedAt(),
                    conversation.getLastMessageAt());
        }
    }

    public record ChatRequest(
            @NotBlank @Size(max = 4000, message = "Question is too long") String question
    ) {
    }

    /**
     * A citation is what separates a usable analyst tool from a plausible-sounding one.
     * Every answer carries back the chunks that produced it so the user can verify.
     */
    public record Citation(
            String documentId,
            String filename,
            Integer chunkIndex,
            Double score,
            String excerpt
    ) {
    }

    public record ChatResponse(
            String conversationId,
            String answer,
            List<Citation> citations,
            String model,
            Integer promptTokens,
            Integer completionTokens
    ) {
    }

    public record MessageResponse(
            String role,
            String content
    ) {
    }
}
