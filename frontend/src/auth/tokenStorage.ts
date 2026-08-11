/**
 * Client-side session state - and an honest account of what it does and does not protect.
 *
 * There is no refresh token here any more. The backend now returns it as an httpOnly,
 * Secure, SameSite=Strict cookie, so this code cannot read it, cannot store it, and cannot
 * leak it. That is the entire point: a script injected into this origin can no longer call
 * `localStorage.getItem` and walk away with a credential that stays valid for seven days on
 * the attacker's own machine.
 *
 * What remains client-side:
 *
 *   - The access token, in a module-level variable. Memory only, so it dies with the tab and
 *     never touches a persistent store. It is short-lived (15 minutes) by design.
 *   - A read of the non-secret "session hint" cookie, described below.
 *
 * What this still does NOT fix, stated plainly:
 *
 *   XSS is not solved. An attacker with script execution on this origin can call the API as
 *   the user for as long as the page is open, and can hit /auth/refresh to keep going, because
 *   the browser attaches the cookie for them. httpOnly changes the shape of the incident from
 *   "credential exfiltrated, replayable off-device for a week" to "session abused while the
 *   victim's tab is open". That is a large improvement and not a cure. Output encoding and a
 *   strict CSP are still what actually prevent XSS.
 *
 *   The backend's refresh tokens are also still stateless and therefore not revocable, so
 *   "log out everywhere" remains impossible regardless of where the token lives.
 */

/**
 * Companion cookie set alongside the refresh cookie. Not httpOnly, holds only "1", and grants
 * nothing on its own.
 *
 * It exists because httpOnly cuts both ways. The app genuinely cannot tell whether a session
 * exists on a cold start, so without a hint every first-time visitor would trigger a
 * guaranteed-to-fail POST /auth/refresh and stare at a "restoring session" spinner before the
 * login form appears. The hint turns that into an instant render for anonymous visitors.
 *
 * Both names are checked because the backend applies the `__Host-` prefix only when the cookie
 * is Secure, which it is not on a plain-HTTP dev server.
 */
const SESSION_HINT_NAMES = ['__Host-ara_session', 'ara_session'];

/** In memory only. Deliberately not persisted. */
let accessToken: string | null = null;

export function getAccessToken(): string | null {
  return accessToken;
}

export function setAccessToken(token: string | null): void {
  accessToken = token;
}

/**
 * Whether attempting a session restore is worthwhile.
 *
 * This is a hint, not an assertion. The cookie can outlive the session's usefulness - if the
 * account was disabled, for example, the hint is still there and the refresh will fail. Treat
 * a false here as "definitely signed out" and a true as "worth one request".
 */
export function hasSessionHint(): boolean {
  try {
    return document.cookie
      .split(';')
      .map((entry) => entry.trim())
      .some((entry) => SESSION_HINT_NAMES.some((name) => entry.startsWith(`${name}=`)));
  } catch {
    // `document` is unavailable in a non-browser context (SSR, tests). Assume no session
    // rather than crashing boot.
    return false;
  }
}

/** Drops in-memory state. The cookies themselves can only be cleared by the server. */
export function clearTokens(): void {
  accessToken = null;
}
