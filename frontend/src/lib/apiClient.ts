import axios, {
  AxiosError,
  type AxiosInstance,
  type AxiosResponse,
  type InternalAxiosRequestConfig,
} from 'axios';
import type { AuthResponse } from '../api/types';
import { clearTokens, getAccessToken, hasSessionHint, setAccessToken } from '../auth/tokenStorage';

const BASE_URL = import.meta.env.VITE_API_BASE_URL ?? '/api/v1';

/**
 * Header the backend's `AuthCsrfFilter` requires on every state-changing /auth call.
 *
 * The value is irrelevant - presence is the signal. The protection comes from the fact that a
 * request carrying a non-standard header is never a "simple" request, so the browser has to
 * run a CORS preflight first, and the backend's origin allow-list refuses anyone else. A
 * cross-site `<form>` cannot set a header at all, which is what closes the forgery path that
 * opened the moment the refresh token became a cookie.
 */
const CSRF_HEADER = 'X-CSRF-Token';
const CSRF_VALUE = '1';

/**
 * The main client. Every application request goes through this instance and therefore through
 * the interceptors below.
 */
export const api: AxiosInstance = axios.create({
  baseURL: BASE_URL,
  headers: { Accept: 'application/json' },
  // Required now that the refresh token is a cookie. Without this axios omits cookies on
  // cross-origin calls, so the Vite dev server (:5173 to :8080) would silently never send the
  // refresh cookie and every reload would look like a logout. It has no effect on the
  // same-origin production deployment behind nginx, where cookies are sent regardless.
  withCredentials: true,
});

/**
 * A second, deliberately bare instance used ONLY to call /auth/refresh.
 *
 * This is not redundancy. If the refresh call went through `api`, its own 401 would be caught
 * by the response interceptor below, which would attempt a refresh, which would 401, forever.
 * An expired refresh token turns into an infinite request loop that hammers the backend and
 * hangs the tab. Refreshing through a client that has no interceptors makes that impossible
 * by construction rather than by a carefully placed flag.
 */
const refreshClient: AxiosInstance = axios.create({
  baseURL: BASE_URL,
  headers: { Accept: 'application/json' },
  withCredentials: true,
});

/* ------------------------------ Request ------------------------------ */

api.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const token = getAccessToken();
  if (token) {
    config.headers.set('Authorization', `Bearer ${token}`);
  }
  // Only the auth endpoints are cookie-authenticated and therefore forgeable. Business
  // endpoints use the bearer header, which cross-site script cannot set. Sending the header
  // everywhere would add a preflight to every single API call for no security benefit.
  if ((config.url ?? '').startsWith('/auth/')) {
    config.headers.set(CSRF_HEADER, CSRF_VALUE);
  }
  return config;
});

/* ------------------------------ Response ----------------------------- */

/**
 * Single-flight refresh.
 *
 * The bug this prevents: a dashboard mounts and fires six requests at once. The access token
 * has expired, so all six come back 401, and a naive interceptor fires six concurrent refresh
 * calls. Even with stateless tokens that is six times the load for one useful result; with
 * rotating or single-use refresh tokens, the later calls invalidate the earlier ones and the
 * user is randomly logged out. It reproduces intermittently and never on your machine.
 *
 * Holding one shared promise means the first 401 starts the refresh and every other 401 waits
 * on that same promise.
 */
let refreshInFlight: Promise<string> | null = null;

/** Set by AuthContext so a failed refresh can clear React state, not just the token store. */
let onAuthFailure: (() => void) | null = null;

export function registerAuthFailureHandler(handler: () => void): void {
  onAuthFailure = handler;
}

async function refreshAccessToken(): Promise<string> {
  // No body and no token to look up: the browser attaches the httpOnly refresh cookie itself.
  // This is exactly why the client can no longer check "do I have a refresh token" up front -
  // it cannot see the cookie, which is what `hasSessionHint()` exists to approximate.
  const response = await refreshClient.post<AuthResponse>(
    '/auth/refresh',
    {},
    { headers: { [CSRF_HEADER]: CSRF_VALUE } },
  );
  setAccessToken(response.data.accessToken);
  return response.data.accessToken;
}

/** Starts a refresh if none is running, otherwise joins the one already in progress. */
export function ensureFreshAccessToken(): Promise<string> {
  if (!refreshInFlight) {
    refreshInFlight = refreshAccessToken().finally(() => {
      // Cleared in `finally` so a failed refresh does not leave a permanently rejected
      // promise cached, which would make every subsequent request fail forever.
      refreshInFlight = null;
    });
  }
  return refreshInFlight;
}

/** Marks a request that has already been retried, so we never retry twice. */
interface RetriableConfig extends InternalAxiosRequestConfig {
  _retried?: boolean;
}

api.interceptors.response.use(
  (response: AxiosResponse) => response,
  async (error: AxiosError) => {
    const config = error.config as RetriableConfig | undefined;
    const status = error.response?.status;

    // Only a 401 is a refresh signal. A 403 means the token was valid and the user simply is
    // not allowed - refreshing would be pointless and would mask a real permissions bug. It
    // is also now the status a failed CSRF check returns, which must never trigger a refresh.
    if (status !== 401 || !config || config._retried) {
      return Promise.reject(error);
    }

    // A 401 from the auth endpoints themselves means bad credentials, not a stale token.
    const url = config.url ?? '';
    if (url.includes('/auth/login') || url.includes('/auth/refresh') || url.includes('/auth/register')) {
      return Promise.reject(error);
    }

    // Cheap pre-check. The refresh cookie is unreadable, so this consults the hint cookie the
    // server sets alongside it - enough to avoid a pointless round trip for a signed-out user.
    if (!hasSessionHint()) {
      onAuthFailure?.();
      return Promise.reject(error);
    }

    config._retried = true;

    try {
      const token = await ensureFreshAccessToken();
      config.headers.set('Authorization', `Bearer ${token}`);
      return api.request(config);
    } catch (refreshError) {
      // The refresh token is expired or rejected. This is a real logout.
      clearTokens();
      onAuthFailure?.();
      return Promise.reject(refreshError);
    }
  },
);
