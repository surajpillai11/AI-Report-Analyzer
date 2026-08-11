import axios from 'axios';
import type { ProblemDetail } from '../api/types';

/**
 * Turns anything thrown by axios into a message worth showing a human.
 *
 * The backend speaks RFC 9457, so the useful text is `detail`, not `message`, and validation
 * failures carry a field-keyed `errors` map. Rendering `error.message` instead gives users
 * "Request failed with status code 400", which tells them nothing and generates a support
 * ticket.
 */
export function describeError(error: unknown, fallback = 'Something went wrong'): string {
  if (axios.isAxiosError(error)) {
    // No response at all: DNS failure, backend down, connection refused, CORS rejection.
    if (!error.response) {
      if (error.code === 'ERR_NETWORK') {
        return 'Cannot reach the server. Check that the backend is running.';
      }
      if (error.code === 'ECONNABORTED') {
        return 'The request timed out.';
      }
      return error.message || fallback;
    }

    const problem = error.response.data as ProblemDetail | undefined;

    // Field errors are the most actionable thing we can show, so prefer them.
    if (problem?.errors) {
      const messages = Object.entries(problem.errors).map(([field, message]) => `${field}: ${message}`);
      if (messages.length > 0) {
        return messages.join('; ');
      }
    }

    if (problem?.detail) {
      return problem.detail;
    }
    if (problem?.title) {
      return problem.title;
    }

    // Last-resort status mapping for anything that did not come from our handler
    // (a proxy 502, for example, which will not be problem+json).
    switch (error.response.status) {
      case 401:
        return 'Your session has expired. Please sign in again.';
      case 403:
        return 'You do not have permission to do that.';
      case 404:
        return 'Not found.';
      case 409:
        return 'That conflicts with the current state.';
      case 413:
        return 'That file is too large.';
      case 415:
        return 'That file type is not supported.';
      case 429:
        return 'Too many requests. Please slow down and try again shortly.';
      default:
        return fallback;
    }
  }

  if (error instanceof Error) {
    return error.message || fallback;
  }
  return fallback;
}

/** Extracts the field-error map from a validation failure, if present. */
export function fieldErrors(error: unknown): Record<string, string> {
  if (axios.isAxiosError(error)) {
    const problem = error.response?.data as ProblemDetail | undefined;
    return problem?.errors ?? {};
  }
  return {};
}

export function statusOf(error: unknown): number | undefined {
  return axios.isAxiosError(error) ? error.response?.status : undefined;
}
