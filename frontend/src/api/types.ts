/**
 * Wire types mirrored from the backend DTO records.
 *
 * These are hand-maintained on purpose rather than guessed. Every field name below was read
 * off the corresponding Java record in `com.surajpillai.reportanalyzer.dto`. If you change a
 * record, change it here - a mismatch is silent at build time and shows up as `undefined` in
 * the UI, which is the most annoying class of bug to track down.
 *
 * A worthwhile upgrade for a larger team: generate this file from the backend's OpenAPI
 * document (exposed at /v3/api-docs by springdoc) with `openapi-typescript`, and fail CI on
 * drift. That removes the maintenance burden and the possibility of disagreement entirely.
 */

/* ------------------------------ Auth ------------------------------ */

export type Role = 'USER' | 'ANALYST' | 'ADMIN';

export interface UserResponse {
  id: string;
  email: string;
  displayName: string | null;
  role: Role;
}

export interface AuthResponse {
  accessToken: string;
  /**
   * Absent in the default backend configuration - the refresh token is delivered as an
   * httpOnly cookie that this code cannot and should not read. The field only appears when
   * `app.auth.cookie.allow-refresh-token-in-body` is enabled for non-browser clients, so the
   * type is optional to make sure nothing in the SPA is written to depend on it.
   */
  refreshToken?: string;
  tokenType: string;
  expiresInSeconds: number;
  user: UserResponse;
}

export interface RegisterRequest {
  email: string;
  password: string;
  displayName?: string;
}

export interface LoginRequest {
  email: string;
  password: string;
}

/* ---------------------------- Documents ---------------------------- */

/**
 * Mirrors the backend `DocumentStatus` enum and its ingestion state machine:
 * UPLOADED -> EXTRACTING -> CHUNKING -> EMBEDDING -> READY | FAILED
 */
export type DocumentStatus =
  | 'UPLOADED'
  | 'EXTRACTING'
  | 'CHUNKING'
  | 'EMBEDDING'
  | 'READY'
  | 'FAILED';

/** Terminal states. Anything else means ingestion is still running and worth polling. */
export const TERMINAL_STATUSES: readonly DocumentStatus[] = ['READY', 'FAILED'];

export function isTerminal(status: DocumentStatus): boolean {
  return TERMINAL_STATUSES.includes(status);
}

export interface DocumentResponse {
  id: string;
  filename: string;
  contentType: string;
  sizeBytes: number;
  status: DocumentStatus;
  chunkCount: number | null;
  characterCount: number | null;
  failureReason: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface UploadAcceptedResponse {
  documentId: string;
  status: DocumentStatus;
  /** True when this content hash already existed for the caller - the upload was a no-op. */
  duplicate: boolean;
  message: string;
}

/**
 * Matches the backend's explicit `PageResponse` envelope.
 *
 * Note this is deliberately NOT Spring Data's `PageImpl` shape (`pageable`, `sort`, `first`,
 * `numberOfElements`, ...). The backend returns a narrow, owned envelope because
 * `PageImpl`'s JSON is an implementation detail that has changed between Spring versions.
 */
export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

/* ---------------------------- Summaries ---------------------------- */

export interface SummaryResponse {
  id: string;
  documentId: string;
  model: string;
  headline: string;
  executiveSummary: string;
  keyFindings: string[];
  risks: string[];
  recommendedActions: string[];
  chunksConsidered: number | null;
  createdAt: string;
}

/* ------------------------------ Chat ------------------------------ */

export interface ConversationResponse {
  id: string;
  documentId: string | null;
  title: string | null;
  createdAt: string;
  lastMessageAt: string | null;
}

export interface Citation {
  documentId: string;
  filename: string;
  chunkIndex: number | null;
  score: number | null;
  excerpt: string;
}

export interface ChatResponse {
  conversationId: string;
  answer: string;
  citations: Citation[];
  model: string;
  promptTokens: number | null;
  completionTokens: number | null;
}

/** Spring AI persists roles as USER / ASSISTANT / SYSTEM / TOOL. */
export interface MessageResponse {
  role: string;
  content: string;
}

/* ------------------------- Errors (RFC 9457) ------------------------- */

/**
 * The backend returns `application/problem+json` per RFC 9457 for every error, including
 * validation failures, where it adds an `errors` map of field name to message.
 */
export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  timestamp?: string;
  errors?: Record<string, string>;
}
