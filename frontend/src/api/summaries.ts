import { api } from '../lib/apiClient';
import type { SummaryResponse } from './types';

/**
 * Fetches the latest stored summary.
 *
 * Returns null on 404 rather than throwing, because "no summary generated yet" is an ordinary
 * state for a freshly ingested document, not an error worth an error banner.
 */
export async function getLatestSummary(documentId: string): Promise<SummaryResponse | null> {
  try {
    const response = await api.get<SummaryResponse>(`/documents/${documentId}/summary`);
    return response.data;
  } catch (error) {
    const status = (error as { response?: { status?: number } }).response?.status;
    if (status === 404) {
      return null;
    }
    throw error;
  }
}

/**
 * Generates a summary. This is a synchronous request that runs a map-reduce over every chunk,
 * so it can legitimately take a long time on a large report - hence the extended timeout.
 * Axios defaults to no timeout, but any proxy or load balancer in front of the API will have
 * its own, which is the usual reason this appears to fail at exactly 60 seconds in staging.
 */
export async function generateSummary(documentId: string, force = false): Promise<SummaryResponse> {
  const response = await api.post<SummaryResponse>(
    `/documents/${documentId}/summary`,
    null,
    { params: { force }, timeout: 300_000 },
  );
  return response.data;
}
