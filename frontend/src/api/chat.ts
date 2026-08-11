import { api } from '../lib/apiClient';
import type { ChatResponse, ConversationResponse, MessageResponse } from './types';

export async function createConversation(input: {
  documentId?: string;
  title?: string;
}): Promise<ConversationResponse> {
  const response = await api.post<ConversationResponse>('/chat/conversations', input);
  return response.data;
}

export async function listConversations(): Promise<ConversationResponse[]> {
  const response = await api.get<ConversationResponse[]>('/chat/conversations');
  return response.data;
}

export async function listMessages(conversationId: string): Promise<MessageResponse[]> {
  const response = await api.get<MessageResponse[]>(`/chat/conversations/${conversationId}/messages`);
  return response.data;
}

export async function deleteConversation(conversationId: string): Promise<void> {
  await api.delete(`/chat/conversations/${conversationId}`);
}

/**
 * Asks a question. Retrieval plus generation, so multi-second latency is normal and the UI
 * must show a pending state rather than appearing frozen.
 */
export async function askQuestion(conversationId: string, question: string): Promise<ChatResponse> {
  const response = await api.post<ChatResponse>(
    `/chat/conversations/${conversationId}/messages`,
    { question },
    { timeout: 120_000 },
  );
  return response.data;
}

/** Mirrors the backend's `@Size(max = 4000)` on the question field. */
export const MAX_QUESTION_LENGTH = 4000;
