import { api } from '../lib/apiClient';
import type { DocumentResponse, PageResponse, UploadAcceptedResponse } from './types';

/**
 * Client-side upload constraints, mirrored from the backend's `IngestionProperties` defaults.
 *
 * These duplicate server rules on purpose - the point is a fast, clear rejection instead of
 * uploading 25 MB over a slow connection only to be told the type is unsupported. This is a
 * courtesy, never a control: the server enforces the same limits independently, because
 * anything checked only in the browser is not enforced at all.
 *
 * Keep these in sync with `app.ingestion.allowed-content-types` and `max-file-size`.
 */
export const MAX_UPLOAD_BYTES = 25 * 1024 * 1024;

export const ALLOWED_CONTENT_TYPES: readonly string[] = [
  'application/pdf',
  'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  'application/vnd.openxmlformats-officedocument.presentationml.presentation',
  'application/msword',
  'text/plain',
  'text/markdown',
  'text/csv',
];

/** The `accept` attribute for the file input. Extensions are friendlier than MIME types here. */
export const UPLOAD_ACCEPT = '.pdf,.doc,.docx,.xlsx,.pptx,.txt,.md,.csv';

export interface UploadValidationResult {
  ok: boolean;
  reason?: string;
}

export function validateUpload(file: File): UploadValidationResult {
  if (file.size === 0) {
    return { ok: false, reason: 'That file is empty.' };
  }
  if (file.size > MAX_UPLOAD_BYTES) {
    return { ok: false, reason: 'That file is larger than the 25 MB limit.' };
  }
  // Browsers sometimes report an empty type for .md and .csv depending on OS registry, so an
  // empty type is allowed through and left to the server (which sniffs with Tika) rather than
  // blocking a legitimate file on a browser quirk.
  if (file.type && !ALLOWED_CONTENT_TYPES.includes(file.type)) {
    return { ok: false, reason: `${file.type} is not a supported document type.` };
  }
  return { ok: true };
}

export async function uploadDocument(
  file: File,
  onProgress?: (percent: number) => void,
): Promise<UploadAcceptedResponse> {
  const form = new FormData();
  // The part name must be exactly "file" - it maps to @RequestPart("file") on the controller.
  form.append('file', file);

  const response = await api.post<UploadAcceptedResponse>('/documents', form, {
    // Content-Type is intentionally not set. The browser must generate it so it can append
    // the multipart boundary; setting it manually produces a request the server cannot parse.
    onUploadProgress: (event) => {
      if (onProgress && event.total) {
        onProgress(Math.round((event.loaded / event.total) * 100));
      }
    },
  });
  return response.data;
}

export async function listDocuments(page = 0, size = 20): Promise<PageResponse<DocumentResponse>> {
  const response = await api.get<PageResponse<DocumentResponse>>('/documents', {
    params: { page, size },
  });
  return response.data;
}

export async function getDocument(documentId: string): Promise<DocumentResponse> {
  const response = await api.get<DocumentResponse>(`/documents/${documentId}`);
  return response.data;
}

export async function deleteDocument(documentId: string): Promise<void> {
  await api.delete(`/documents/${documentId}`);
}
