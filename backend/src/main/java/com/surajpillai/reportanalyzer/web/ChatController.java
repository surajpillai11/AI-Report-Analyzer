package com.surajpillai.reportanalyzer.web;

import com.surajpillai.reportanalyzer.dto.ChatDtos.ChatRequest;
import com.surajpillai.reportanalyzer.dto.ChatDtos.ChatResponse;
import com.surajpillai.reportanalyzer.dto.ChatDtos.ConversationResponse;
import com.surajpillai.reportanalyzer.dto.ChatDtos.CreateConversationRequest;
import com.surajpillai.reportanalyzer.dto.ChatDtos.MessageResponse;
import com.surajpillai.reportanalyzer.security.CurrentUser;
import com.surajpillai.reportanalyzer.service.RagChatService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/chat")
@Tag(name = "Conversational RAG")
public class ChatController {

    private final RagChatService chatService;

    public ChatController(RagChatService chatService) {
        this.chatService = chatService;
    }

    @PostMapping("/conversations")
    @Operation(summary = "Start a conversation, optionally scoped to a single document")
    public ResponseEntity<ConversationResponse> create(@Valid @RequestBody CreateConversationRequest request) {
        ConversationResponse created = chatService.createConversation(
                CurrentUser.requireId(), request.documentId(), request.title());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/conversations")
    @Operation(summary = "List the caller's conversations")
    public List<ConversationResponse> list() {
        return chatService.listConversations(CurrentUser.requireId());
    }

    @GetMapping("/conversations/{conversationId}/messages")
    @Operation(summary = "Replay the stored message window for a conversation")
    public List<MessageResponse> messages(@PathVariable String conversationId) {
        return chatService.history(CurrentUser.requireId(), conversationId).stream()
                .map(message -> new MessageResponse(
                        message.getMessageType().getValue(),
                        message.getText()))
                .toList();
    }

    @DeleteMapping("/conversations/{conversationId}")
    @Operation(summary = "Delete a conversation and its stored message history")
    public ResponseEntity<Void> delete(@PathVariable String conversationId) {
        chatService.deleteConversation(CurrentUser.requireId(), conversationId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/conversations/{conversationId}/messages")
    @Operation(summary = "Ask a question; answers are grounded in the caller's own documents")
    public ChatResponse ask(@PathVariable String conversationId, @Valid @RequestBody ChatRequest request) {
        return chatService.ask(CurrentUser.requireId(), conversationId, request.question());
    }
}
