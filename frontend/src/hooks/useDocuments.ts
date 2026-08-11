import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  deleteDocument,
  getDocument,
  listDocuments,
  uploadDocument,
} from '../api/documents';
import { isTerminal, type DocumentResponse, type PageResponse } from '../api/types';

export const documentKeys = {
  all: ['documents'] as const,
  page: (page: number, size: number) => ['documents', 'page', page, size] as const,
  detail: (id: string) => ['documents', 'detail', id] as const,
};

/** Backs off from 2s to 10s so a long ingest does not generate hundreds of requests. */
function pollInterval(attempt: number): number {
  return Math.min(2000 * 2 ** Math.floor(attempt / 4), 10_000);
}

/**
 * Lists documents, polling only while at least one is still being processed.
 *
 * This is the counterpart to the backend returning 202 Accepted. Without polling, a user
 * uploads a file, sees status "Queued", and nothing ever changes until they manually reload -
 * which looks exactly like a broken upload.
 *
 * The condition matters as much as the polling. A fixed `refetchInterval` would hammer the API
 * forever on an idle dashboard; here the interval is a function of the data, so it stops by
 * itself the moment every document reaches READY or FAILED.
 */
export function useDocumentsPage(page: number, size = 20) {
  return useQuery({
    queryKey: documentKeys.page(page, size),
    queryFn: () => listDocuments(page, size),
    refetchInterval: (query) => {
      const data = query.state.data as PageResponse<DocumentResponse> | undefined;
      if (!data) return false;
      const anyPending = data.content.some((doc) => !isTerminal(doc.status));
      return anyPending ? pollInterval(query.state.dataUpdateCount) : false;
    },
    // Keep polling when the tab is backgrounded; otherwise a user who switches tabs during a
    // long ingest returns to stale state. React Query pauses background refetches by default.
    refetchIntervalInBackground: true,
    placeholderData: (previous) => previous,
  });
}

/** Same conditional-polling idea for a single document's detail view. */
export function useDocument(documentId: string | undefined) {
  return useQuery({
    queryKey: documentKeys.detail(documentId ?? ''),
    queryFn: () => getDocument(documentId as string),
    enabled: Boolean(documentId),
    refetchInterval: (query) => {
      const data = query.state.data as DocumentResponse | undefined;
      if (!data) return false;
      return isTerminal(data.status) ? false : pollInterval(query.state.dataUpdateCount);
    },
    refetchIntervalInBackground: true,
  });
}

export function useUploadDocument() {
  const queryClient = useQueryClient();

  return useMutation({
    mutationFn: (input: { file: File; onProgress?: (percent: number) => void }) =>
      uploadDocument(input.file, input.onProgress),
    onSuccess: () => {
      // Invalidate rather than optimistically insert. The server owns the document id, the
      // duplicate-detection outcome, and the initial status; guessing any of those means the
      // row flickers or contradicts the server a moment later.
      void queryClient.invalidateQueries({ queryKey: documentKeys.all });
    },
  });
}

export function useDeleteDocument() {
  const queryClient = useQueryClient();

  return useMutation({
    mutationFn: (documentId: string) => deleteDocument(documentId),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: documentKeys.all });
    },
  });
}
