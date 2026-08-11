import axios from 'axios';
import { api } from '../lib/apiClient';
import type { AuthResponse, LoginRequest, RegisterRequest, UserResponse } from './types';

/**
 * Mirrors the backend's `@Size(min = 12)` on the register password.
 *
 * Duplicating the rule is what lets the form say "at least 12 characters" while the user is
 * typing instead of after a round trip. Setting this to 8 because it "feels standard" is the
 * classic version of this mistake: the form passes, the request fails, and the error looks
 * like a backend bug.
 */
export const MIN_PASSWORD_LENGTH = 12;

export async function login(payload: LoginRequest): Promise<AuthResponse> {
  const response = await api.post<AuthResponse>('/auth/login', payload);
  return response.data;
}

export async function register(payload: RegisterRequest): Promise<AuthResponse> {
  const response = await api.post<AuthResponse>('/auth/register', payload);
  return response.data;
}

/**
 * Clears the refresh cookie server-side.
 *
 * This has to be a request now. The cookie is httpOnly, so the browser will not let script
 * delete it - dropping in-memory state alone would leave a valid refresh cookie sitting in the
 * browser, and the next page load would silently sign the user back in.
 *
 * Errors are swallowed on purpose: a logout that fails because the network is down must still
 * clear local state, otherwise the user is stuck in a session they have asked to leave.
 */
export async function logout(): Promise<void> {
  try {
    await api.post('/auth/logout');
  } catch {
    /* Intentionally ignored - see above. */
  }
}

export async function fetchCurrentUser(): Promise<UserResponse> {
  const response = await api.get<UserResponse>('/auth/me');
  return response.data;
}

/** True when the error means "not authenticated", as opposed to a transport failure. */
export function isUnauthorized(error: unknown): boolean {
  return axios.isAxiosError(error) && error.response?.status === 401;
}
