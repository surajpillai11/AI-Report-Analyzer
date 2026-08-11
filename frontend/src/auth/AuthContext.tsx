import {
  createContext,
  useCallback,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import type { AuthResponse, UserResponse } from '../api/types';
import {
  fetchCurrentUser,
  login as loginRequest,
  logout as logoutRequest,
  register as registerRequest,
} from '../api/auth';
import { ensureFreshAccessToken, registerAuthFailureHandler } from '../lib/apiClient';
import { clearTokens, hasSessionHint, setAccessToken } from './tokenStorage';

export interface AuthState {
  user: UserResponse | null;
  /** True until the initial session-restore attempt finishes. */
  initialising: boolean;
  login: (email: string, password: string) => Promise<void>;
  register: (email: string, password: string, displayName?: string) => Promise<void>;
  /** Asynchronous now: clearing an httpOnly cookie requires a request to the server. */
  logout: () => Promise<void>;
}

export const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<UserResponse | null>(null);
  const [initialising, setInitialising] = useState(true);

  const applyAuthResponse = useCallback((auth: AuthResponse) => {
    // Only the access token is handled here. The refresh token arrived as a Set-Cookie header
    // that this code never sees, which is the whole point of the change.
    setAccessToken(auth.accessToken);
    setUser(auth.user);
  }, []);

  /**
   * Signs out.
   *
   * The UI is cleared first and the request is awaited afterwards so the user never watches a
   * spinner to leave. The request itself cannot be skipped: script cannot delete an httpOnly
   * cookie, so without it the refresh cookie survives and the next reload signs them back in.
   *
   * Still honest about the limit: this expires the cookie in this browser. The underlying JWT
   * remains cryptographically valid until it expires, because the backend's refresh tokens are
   * stateless. There is no "log out everywhere".
   */
  const logout = useCallback(async () => {
    clearTokens();
    setUser(null);
    await logoutRequest();
  }, []);

  /**
   * Lets the axios interceptor drop React state when a refresh definitively fails. Without
   * this the token store is empty but the UI still believes it is signed in, so the user sees
   * a shell full of failing requests instead of the login page.
   */
  useEffect(() => {
    registerAuthFailureHandler(() => {
      clearTokens();
      setUser(null);
    });
  }, []);

  /**
   * Session restore on boot.
   *
   * The access token lives in memory only, so a reload always starts without one. The refresh
   * cookie is invisible to this code, so the non-secret hint cookie decides whether a restore
   * is worth attempting - skipping a guaranteed 401 and a spinner for anonymous visitors. The
   * cookie itself is what actually authenticates the call; the hint only gates it.
   */
  useEffect(() => {
    let cancelled = false;

    async function restore() {
      if (!hasSessionHint()) {
        if (!cancelled) setInitialising(false);
        return;
      }
      try {
        await ensureFreshAccessToken();
        const current = await fetchCurrentUser();
        if (!cancelled) setUser(current);
      } catch {
        // Expired or rejected refresh token. Not an error worth surfacing - it is simply a
        // session that ended while the tab was closed.
        clearTokens();
      } finally {
        if (!cancelled) setInitialising(false);
      }
    }

    void restore();
    return () => {
      cancelled = true;
    };
  }, []);

  const login = useCallback(
    async (email: string, password: string) => {
      applyAuthResponse(await loginRequest({ email, password }));
    },
    [applyAuthResponse],
  );

  const register = useCallback(
    async (email: string, password: string, displayName?: string) => {
      const payload = displayName?.trim()
        ? { email, password, displayName: displayName.trim() }
        : { email, password };
      applyAuthResponse(await registerRequest(payload));
    },
    [applyAuthResponse],
  );

  const value = useMemo<AuthState>(
    () => ({ user, initialising, login, register, logout }),
    [user, initialising, login, register, logout],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
