package com.surajpillai.reportanalyzer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Cookie attributes for the refresh-token cookie.
 *
 * <p>Every default here is the secure one. The knobs exist so a local HTTP developer can
 * relax them deliberately, not so that a careless deployment can drift into an insecure
 * state by accident.
 *
 * @param name         base cookie name, before any prefix is applied
 * @param secure       send only over HTTPS. Keep {@code true} everywhere except plain-HTTP dev
 * @param sameSite     {@code Strict}, {@code Lax} or {@code None}
 * @param hostPrefix   apply the {@code __Host-} cookie name prefix when the attributes allow it
 * @param sessionHintName non-secret companion cookie that tells the SPA a session probably exists
 * @param allowRefreshTokenInBody escape hatch for non-browser clients; see below
 */
@Validated
@ConfigurationProperties(prefix = "app.auth.cookie")
public record AuthCookieProperties(
        String name,
        Boolean secure,
        String sameSite,
        Boolean hostPrefix,
        String sessionHintName,
        Boolean allowRefreshTokenInBody
) {

    public AuthCookieProperties {
        if (name == null || name.isBlank()) {
            name = "ara_refresh";
        }
        if (secure == null) {
            secure = Boolean.TRUE;
        }
        if (sameSite == null || sameSite.isBlank()) {
            // Strict, not Lax. The refresh endpoint is only ever called by our own JavaScript
            // from a page already loaded on this origin, so Strict costs nothing here - the
            // usual Strict downside (arriving from an external link without a session) does
            // not apply, because the cookie is attached to a later same-site XHR rather than
            // to the initial top-level navigation.
            sameSite = "Strict";
        }
        if (hostPrefix == null) {
            hostPrefix = Boolean.TRUE;
        }
        if (sessionHintName == null || sessionHintName.isBlank()) {
            sessionHintName = "ara_session";
        }
        if (allowRefreshTokenInBody == null) {
            // Off by default: the entire point of this change is that the refresh token never
            // reaches JavaScript. Turning it on re-opens exactly the exposure the cookie
            // closes, so it exists only for native/CLI clients that cannot hold a cookie jar.
            allowRefreshTokenInBody = Boolean.FALSE;
        }
    }

    /**
     * Whether the {@code __Host-} prefix can legally be used with the configured attributes.
     *
     * <p>The prefix is not decoration. A cookie named {@code __Host-*} cannot carry a
     * {@code Domain} attribute and must use {@code Path=/}, which means a sibling subdomain
     * cannot overwrite it. That matters: without the prefix, an attacker who takes over
     * {@code anything.example.com} can plant their own refresh cookie on the victim's browser
     * and silently move the victim into the attacker's account - so the victim's next upload
     * lands in the attacker's document library. OWASP recommends the prefix for this reason.
     *
     * <p>The browser enforces the prefix rules by <em>silently discarding</em> a
     * non-conforming cookie. A misconfiguration therefore does not raise an error; it just
     * means nobody can ever stay logged in, with no clue in the logs as to why. Rather than
     * letting that happen, the prefix is dropped automatically when {@code secure} is off,
     * and the fact is logged at startup.
     */
    public boolean hostPrefixUsable() {
        return hostPrefix && secure;
    }

    /** Cookie name actually sent to the browser. */
    public String effectiveName() {
        return hostPrefixUsable() ? "__Host-" + name : name;
    }

    /** Session-hint cookie name, prefixed on the same terms. */
    public String effectiveSessionHintName() {
        return hostPrefixUsable() ? "__Host-" + sessionHintName : sessionHintName;
    }

    /**
     * {@code __Host-} mandates {@code Path=/}.
     *
     * <p>Scoping the cookie to {@code /api/v1/auth} would be marginally tidier, since the
     * refresh token would then never be transmitted on document or chat calls. That is a
     * smaller win than the subdomain-overwrite protection the prefix buys, and the two are
     * mutually exclusive, so the prefix wins.
     */
    public String path() {
        return "/";
    }
}
