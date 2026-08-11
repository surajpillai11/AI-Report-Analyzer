# AI Report Analyzer

Intelligent document summarization and a conversational assistant over your own documents,
built with Retrieval-Augmented Generation.

Java 21 · Spring Boot 4.1.0 · Spring AI 2.0.0 · MySQL 8.4 · ChromaDB · Gemini

This drop is the **backend only**. The React/Vite/Tailwind frontend is a deliberate second
pass — the API contract below is stable enough to build against.

---

## Why the versions differ from the original brief

You specified Spring Boot 3 and Spring AI (unversioned). Both were changed, deliberately:

| You asked for | Shipped | Why |
|---|---|---|
| Spring Boot 3 | **4.1.0** | Boot 3.5.x reached end of open-source support on 30 June 2026 ([HeroDevs EOL tracker](https://www.herodevs.com/blog-posts/spring-boot-versions-eol-dates-and-latest-releases-april-2026)). Starting a new enterprise project on an unsupported line means no free security patches from day one. |
| Spring AI (latest 1.x assumed) | **2.0.0** | [Spring AI 2.0.0 GA](https://spring.io/blog/2026/06/12/spring-ai-2-0-0-GA-available-now/) is the line that targets Boot 4. Spring AI 1.x does not. |
| ChromaDB | **ChromaDB, kept** | It is the right call for a single-node project. See [the honest limitation](#the-chromadb-limitation-you-should-know-about) below and the pgvector note. |

Note that 1.x also shipped two CVE fix releases during 2026 ([1.1.3](https://spring.io/blog/2026/03/17/spring-ai-2-0-0-M3-and-1-1-3-and-1-0-4-available), [1.1.5](https://spring.io/blog/2026/04/27/spring-ai-1-0-6-1-1-5-2-0-0-M5-available-now)) — another reason to sit on the actively developed line.

---

## Architecture

```
                       ┌──────────────────────────────────────────┐
   POST /documents ───▶│ DocumentController        202 Accepted   │
                       └───────────────┬──────────────────────────┘
                                       │ (after tx commit)
                                       ▼
                       ┌──────────────────────────────────────────┐
                       │ DocumentIngestionService                 │
                       │  UPLOADED → EXTRACTING → CHUNKING        │
                       │           → EMBEDDING  → READY | FAILED  │
                       └──┬──────────────┬───────────────────┬────┘
                          │ Tika         │ TokenTextSplitter │ Gemini
                          │              │                   │ embeddings
                          ▼              ▼                   ▼
                    raw text        chunks           ┌──────────────┐
                                                     │  ChromaDB    │
   POST /chat/.../messages                           │  owner_id-   │
            │                                        │  scoped      │
            ▼                                        └──────┬───────┘
   ┌────────────────────┐   retrieve (hard-filtered)         │
   │ RagChatService     │◀───────────────────────────────────┘
   │ RetrievalAugmenta- │
   │ tionAdvisor        │──▶ Gemini chat ──▶ answer + citations
   └────────────────────┘
            │
            ▼
   MySQL: users, documents, summaries, conversations,
          SPRING_AI_CHAT_MEMORY (Spring AI JDBC chat memory)
```

### Request flow, in words

1. **Upload** returns `202 Accepted` immediately. Extraction and embedding of a 200-page PDF takes tens of seconds; holding an HTTP connection open for that is how you exhaust a connection pool.
2. **Ingestion** runs on a bounded executor, and is submitted *after* the database transaction commits — otherwise the async thread can start and fail to find a row the committing thread has not yet written.
3. **Chat** retrieves from Chroma with a hard `owner_id` filter, then augments the prompt. Conversation history is persisted by Spring AI's JDBC chat-memory repository.

### Deliberate decisions

**Summarization is map-reduce, not one giant prompt.** Documents exceed the context window, and even when they fit, quality degrades in the middle of long inputs. Chunks are summarized in parallel (`mapChatClient`), then merged (`reduceChatClient`). Three separate `ChatClient` beans exist because a QA prompt, a map prompt, and a reduce prompt want genuinely different system instructions — sharing one client and swapping prompts per call is how prompt bugs get subtle.

**Temperature is 0.1, not 0.7.** For document analysis, model creativity manifests as invented figures. This is a factual-extraction task.

**Multi-tenancy is enforced twice.** Repositories query on `(id, ownerId)` rather than `findById`, so a valid ID belonging to another tenant returns 404, not someone else's document. Vector search applies an `owner_id` metadata filter built with `FilterExpressionBuilder` — never string concatenation, which would be injectable into the filter grammar.

**Flyway owns the schema**, with `ddl-auto: validate`. Hibernate's `update` mode never drops or narrows anything, silently accumulating drift until a staging database and production database no longer match.

**No `ObjectMapper` anywhere.** Summary key-points and similar lists are JPA `@ElementCollection` child tables. JSON blobs in a relational column are unqueryable, unindexable, and unmigratable.

**Errors are RFC 9457 `ProblemDetail`.** A machine-readable `type` and `status` beats a bespoke error envelope the frontend has to special-case.

---

## Prerequisites

- JDK 21+
- Docker and Docker Compose
- A Gemini API key from [Google AI Studio](https://aistudio.google.com/apikey)

## Run it

```bash
cp .env.example .env
# edit .env: set GEMINI_API_KEY and a JWT_SECRET of at least 32 characters
docker compose up --build
```

MySQL and ChromaDB start first; the backend waits on their healthchecks rather than
crash-looping against a database that has not finished initializing.

> **ChromaDB must be 1.x.** Spring AI 2.0.0's client is v2-only: every path in
> `spring-ai-chroma-store-2.0.0.jar` is
> `/api/v2/tenants/{tenant}/databases/{database}/collections/...`, with no v1 fallback. That
> shape arrived with Chroma's 1.0.0 Rust rewrite, so a 0.6.x server cannot serve it. The
> mirror image of this mismatch is [spring-ai#2648](https://github.com/spring-projects/spring-ai/issues/2648),
> where a v1-only Spring AI met Chroma 1.0.0 and got `410 Gone — The v1 API is deprecated`.
> [Spring AI's Chroma docs](https://docs.spring.io/spring-ai/reference/api/vectordbs/chroma.html)
> run `chroma-core/chroma:1.0.0`; the compose file pins `1.0.15`. Note also that 1.0.0 moved
> the container data directory from `/chroma/chroma` to `/data`
> ([Chroma migration notes](https://docs.trychroma.com/docs/overview/migration)) — mounting
> the old path against a 1.x image gives you a store that silently loses every embedding on
> restart.

- API: `http://localhost:8080`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- Health: `http://localhost:8080/actuator/health`

### Run the backend against containerized dependencies

```bash
docker compose up -d mysql chromadb
cd backend
GEMINI_API_KEY=... JWT_SECRET=... ./mvnw spring-boot:run
```

### Tests

```bash
cd backend
GEMINI_API_KEY=test-key \
JWT_SECRET=test-only-secret-value-that-is-long-enough-for-hs256-abcdefgh \
  ./mvnw test
```

20 tests, H2-backed, AI beans mocked. They verify the whole context wires up and — more
usefully — that the security posture actually holds: anonymous callers get 401, garbage
bearer tokens get 401, unmapped paths are denied rather than silently open, password hashes
never appear in a response body, and **a refresh token cannot be replayed as an access
token**. That last one is the entire reason the `typ` claim exists; without the custom
validator a 7-day refresh token would authenticate business calls for a week.

The cookie tests assert the attributes rather than the happy path, because a refresh cookie
with one attribute missing still "works" in every manual test while being worthless: the
refresh token is absent from every response body, the cookie is `HttpOnly`, `Secure`,
`SameSite=Strict` and `__Host-` prefixed, a body-supplied refresh token is *ignored* rather
than honoured, logout expires both cookies, and a request without `X-CSRF-Token` or with a
foreign `Origin` is rejected with 403.

> **A bug these tests found.** `/auth/refresh` had never worked. `AuthService` injected the
> `@Primary` `JwtDecoder`, which carries `AccessTokenOnlyValidator` — so it rejected the very
> `typ=refresh` token it was meant to accept. The old suite only asserted the *negative* case
> (a refresh token must not authenticate business calls), which passed for the wrong reason,
> so the failure stayed hidden. Fixed with a separate `refreshTokenDecoder` bean. The lesson
> generalises: an assertion that something is rejected is not evidence the accepting path works.

---

## API

All endpoints are under `/api/v1`. Everything except register/login/refresh/logout requires
`Authorization: Bearer <accessToken>`.

### Auth

| Method | Path | Notes |
|---|---|---|
| POST | `/auth/register` | → 201, access token + user in body; refresh token **set as a cookie** |
| POST | `/auth/login` | → 200, same |
| POST | `/auth/refresh` | Reads the refresh cookie, returns a new access token, re-sets the cookie |
| POST | `/auth/logout` | → 204, always. Expires both cookies |
| GET | `/auth/me` | Current principal |

Every non-GET call under `/api/v1/auth/**` must send the header `X-CSRF-Token` with any
non-blank value, and must not send a cross-origin `Origin`. See the CSRF section below.

### Documents

| Method | Path | Notes |
|---|---|---|
| POST | `/documents` | Multipart upload → **202**, returns document with status `UPLOADED` |
| GET | `/documents` | Paged, page size capped at 100 |
| GET | `/documents/{id}` | Poll `status` here until `READY` |
| DELETE | `/documents/{id}` | Removes row, file, and vectors |

Re-uploading identical content is idempotent per owner — a SHA-256 content hash is unique
per `(owner_id, hash)`, and the hash is computed while streaming to storage, so the file is
read once, not twice.

### Summaries

| Method | Path | Notes |
|---|---|---|
| GET | `/documents/{id}/summary` | Latest summary; 409 if document is not `READY` |
| POST | `/documents/{id}/summary?force=true` | Regenerate |

### Chat

| Method | Path | Notes |
|---|---|---|
| POST | `/chat/conversations` | Create |
| GET | `/chat/conversations` | List |
| DELETE | `/chat/conversations/{id}` | Delete |
| GET | `/chat/conversations/{id}/messages` | History |
| POST | `/chat/conversations/{id}/messages` | Ask a question; returns answer + source chunks |

---

## Four traps this codebase already walked into

These are all real failures hit while building it, each one verified against the actual
jars rather than guessed. They are documented inline in the source too.

**1. `QuestionAnswerAdvisor` does not exist in Spring AI 2.0.** Nearly every RAG tutorial
online uses it. The 2.0 replacement is `RetrievalAugmentationAdvisor` from the
`spring-ai-rag` module, which is a more composable pipeline —
query transformer → retriever → augmenter.

**2. `spring-ai-google-genai` contains chat classes only — zero embedding classes.**
Embeddings live in `spring-ai-google-genai-embedding`, which the autoconfigure POM declares
`<optional>true</optional>`, so it is **not** pulled in transitively. Without an explicit
dependency there is no `EmbeddingModel` bean, and the failure is at startup, not at compile
time. `mvn compile` passes cleanly right up until the app refuses to boot.

**3. Chat and embedding credentials bind to different property prefixes.** Chat reads
`spring.ai.google.genai.api-key`. The embedding autoconfiguration binds a completely
separate `spring.ai.google.genai.embedding.*` prefix. Set only the first and startup dies
with `IllegalArgumentException: Google GenAI project-id must be set!` — a message that
points at Vertex AI, which you are not using, while the chat model is configured perfectly.
Duplicating the key looks redundant; it is required.

**4. Boot 4 modularised the test infrastructure.** `spring-boot-starter-test` no longer
carries the MockMvc slice, so `@AutoConfigureMockMvc` produces a bare "cannot find symbol"
that reads like a typo. You need `spring-boot-starter-webmvc-test`, and the annotations
moved package: `org.springframework.boot.test.autoconfigure.web.servlet` →
`org.springframework.boot.webmvc.test.autoconfigure`. The same modularisation renamed
`spring-boot-starter-web` → `spring-boot-starter-webmvc` and
`spring-boot-starter-oauth2-resource-server` →
`spring-boot-starter-security-oauth2-resource-server`; the old names still resolve as
deprecated aliases, so nothing warns you. See the
[Spring Boot 4.0 Migration Guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide).

Valid model identifiers are enum-constrained, so a plausible-looking typo fails at startup.
Chat accepts `gemini-2.5-flash`, `gemini-2.5-pro`, `gemini-2.0-flash-001` and a few others;
text embeddings accept **only** `text-embedding-004`, `text-multilingual-embedding-002`, and
`gemini-embedding-001`.

---

## The ChromaDB limitation you should know about

Chroma has no metadata-only scan. To load a document's chunks in their original order,
`loadChunksInOrder` has to issue a similarity search with `similarityThresholdAll()` and a
large `topK`, then re-sort in memory by `chunk_index`. That is a workaround, not a design.

With **pgvector** the same operation is an indexed `SELECT ... ORDER BY chunk_index`, and
your vectors live in the database you already operate, back up, and monitor — one fewer
service, transactional consistency between a document row and its vectors, and no
dual-write to keep in sync.

**Recommendation:** Chroma is fine here and keeps the dev loop simple. If this grows past a
single node, or if summarization latency becomes the bottleneck, move to pgvector.
The `VectorStore` abstraction means that change is a dependency swap and a configuration
block, not a rewrite — which is precisely why the code depends on `VectorStore` and never on
`ChromaVectorStore`.

---

## Known limits before you put this in production

Stated plainly rather than buried:

- **Rate limiting is per-replica and in-memory.** Three pods mean roughly three times the configured limit, and a restart resets every bucket. Acceptable and honest for a single node; for a cluster, move the counter to Redis or push the limit out to the API gateway, where it usually belongs.
- **Storage is the local filesystem.** Fine for one node, wrong the moment you scale horizontally. `StorageService` is an interface with exactly one implementation for this reason — S3 or GCS is a new class, not a refactor.
- **Refresh tokens are stateless and therefore not revocable.** `/auth/refresh` re-issues, it does not rotate, and `/auth/logout` only expires the cookie **in the browser that called it** — a token already copied elsewhere stays valid until it expires. If you need real revocation, persist a token ID allow-list or switch to opaque refresh tokens; both make logout a database write.
- **CSRF defence is the custom-header pattern, not a synchroniser token.** It is sound for a JSON API but it is not free of assumptions — see the caveats spelled out below.
- **No observability beyond Prometheus metrics and health.** For RAG specifically you will want per-stage ingestion timings and retrieval-quality telemetry.
- **BCrypt strength is 12.** Roughly 4x the CPU per login versus Spring's default of 10. Measure it against your expected login QPS before raising it.

---

## Configuration

Everything is environment-driven; see `.env.example`. The variables that matter:

| Variable | Purpose |
|---|---|
| `GEMINI_API_KEY` | Gemini API key. Required. |
| `JWT_SECRET` | HS256 signing secret, **32+ characters**. Required. |
| `MYSQL_*` | Database name, user, password |
| `CORS_ALLOWED_ORIGINS` | Allow-list; defaults to `http://localhost:5173,http://localhost:3000` |
| `FRONTEND_PORT` | Host port for the frontend container; defaults to `3000` |
| `AUTH_COOKIE_NAME` | Refresh cookie base name; defaults to `ara_refresh` |
| `AUTH_COOKIE_SECURE` | Defaults to `true`. **Set `false` only for plain-HTTP local dev.** |
| `AUTH_COOKIE_SAME_SITE` | `Strict` (default), `Lax`, or `None` |
| `AUTH_COOKIE_HOST_PREFIX` | Defaults to `true` — prepend `__Host-` when the attributes permit it |
| `AUTH_SESSION_HINT_NAME` | Non-secret readable hint cookie; defaults to `ara_session` |
| `AUTH_ALLOW_REFRESH_TOKEN_IN_BODY` | Defaults to `false`. Migration escape hatch only |

`allowCredentials` is now **`true`**, which it must be for the browser to send the refresh
cookie. That makes the origin allow-list load-bearing rather than cosmetic: the CORS spec
forbids `*` with credentials, and a reflect-any-origin implementation combined with
credentials is one of the more reliable ways to hand your API to any site on the internet.
Keep `CORS_ALLOWED_ORIGINS` an explicit list.

---

## Frontend

React 19 + Vite 8 + Tailwind CSS 4 + Axios, in `frontend/`.

```bash
cd frontend
npm install
npm run dev        # http://localhost:5173, proxies /api to localhost:8080
npm run build      # tsc -b && vite build -> dist/
npm run preview    # serve the production bundle locally
```

The dev server proxies `/api` to `http://localhost:8080`, and in Docker nginx proxies `/api/`
to the backend service. Both mean the browser sees a single origin, so `VITE_API_BASE_URL`
stays unset and the app calls the relative path `/api/v1`. Set it only if you deliberately
split the origins — and then add the frontend origin to `CORS_ALLOWED_ORIGINS`.

### Where the tokens live

The access token is held **in memory only**, in a module-level variable. It never touches
`localStorage`, so an XSS payload cannot read it out of storage after the fact — it survives
only as long as the tab.

The refresh token is **never visible to JavaScript at all**. It is set by the server as an
`HttpOnly; Secure; SameSite=Strict; Path=/` cookie named `__Host-ara_refresh`, and it is
omitted from every response body (`AuthResponse` is `@JsonInclude(NON_NULL)` and the field is
simply not populated). The frontend has no code path that can read, store, or forward it.

**What this does and does not buy you.** It removes the *persistent* theft case: an XSS
payload can no longer read a long-lived credential out of storage and exfiltrate it for use
from the attacker's machine later. It does **not** stop an attacker who is executing script on
your page right now — they can simply call your API from the victim's browser, and the cookie
rides along. HttpOnly cookies raise the cost of XSS; they do not neutralise it. The real
mitigation is still CSP, output encoding, and dependency hygiene.

#### The `__Host-` prefix, and its trap

`__Host-` is [recommended by OWASP](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html)
because a cookie carrying it cannot be set or overwritten by a sibling subdomain — it defeats
subdomain-based cookie fixation, which `Secure` alone does not.

The trap: browsers enforce the prefix by **silently discarding** any `__Host-` cookie that is
not `Secure`, has a `Domain`, or has a `Path` other than `/`. There is no error and no console
warning. On a plain-HTTP dev box you would simply have a login that never persists, with
nothing to debug. `AuthCookieProperties.hostPrefixUsable()` therefore drops the prefix
automatically when `secure=false`, and logs a startup warning so the degraded state is visible
rather than mysterious.

#### The session-hint cookie

Because the refresh cookie is invisible to script, the app cannot tell "signed out" from
"signed in, access token lost on reload" — so on every cold boot it would fire a `/auth/refresh`
that 401s for anonymous visitors, adding a request and a redirect flash to the login page.

Alongside the real cookie the server sets `__Host-ara_session=1`, which is **readable,
non-secret, and carries no authority whatsoever** — its only claim is "a refresh cookie was
issued to this browser." Forging it grants nothing; you get a 401 from the refresh call one
step later. It is a UI optimisation, not a security control, and it is deliberately a separate
cookie so no one is tempted to make the readable one meaningful.

#### CSRF: why a custom header, and what it assumes

Moving the credential into a cookie means the browser now attaches it automatically, which is
precisely the condition CSRF exploits. `SameSite=Strict` is the first line of defence, but
[OWASP is explicit](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html)
that SameSite alone is insufficient in most deployments — it is scoped to the registrable
domain, not the origin, so any sibling subdomain is "same site."

`AuthCsrfFilter` therefore requires a custom `X-CSRF-Token` header on every non-safe
`/api/v1/auth/**` request. OWASP calls this pattern "particularly well suited for AJAX or API
endpoints," and notes that **no token value is needed** — the header's *presence* is the
signal. A cross-origin page cannot set a custom header without triggering a CORS preflight,
which the origin allow-list fails. The filter additionally verifies `Origin` against that same
allow-list as defence in depth, per the same guidance.

Three honest caveats:

1. It only works because a header cannot be added to a `<form>` submission. Never accept
   `application/x-www-form-urlencoded`, `multipart/form-data`, or `text/plain` on these
   endpoints — those are "simple requests" and skip preflight entirely.
2. It rests on the browser correctly enforcing preflight. Historic browser and plugin bugs
   have broken that assumption.
3. **XSS defeats it, completely.** Script on your origin can add any header it likes. CSRF
   defences assume your origin is not already compromised.

The header is attached only to `/auth/**` calls. Business endpoints authenticate with a bearer
token from memory — no ambient credential, so no CSRF exposure, and adding the header there
would force a needless preflight on every request.

#### What logout actually does

`POST /auth/logout` returns 204 unconditionally and expires both cookies by re-sending them
with `Max-Age=0`. Two things worth being precise about:

- **It is not revocation.** The JWT stays cryptographically valid until it expires. Logout
  deletes the browser's copy; it does not invalidate the token.
- **The clearing cookie must match every attribute** — same name, `Path`, `Secure`, `SameSite`
  — or the browser treats it as a different cookie and the original survives. This is the
  most common way "logout doesn't work" bugs happen, and it is why clearing goes through the
  same `RefreshTokenCookieService` that wrote the cookie rather than being hand-rolled at the
  call site.

### Frontend decisions worth knowing

**Single-flight token refresh.** When an access token expires, several queries usually 401 at
once. Refreshing per failed request fires N concurrent refreshes; with refresh-token rotation
the first one invalidates the token the others are using, and the user is logged out at
random. A shared in-flight promise means N concurrent 401s produce exactly one refresh.

**A separate bare Axios instance for `/auth/refresh`.** If the refresh call went through the
main instance, an expired refresh token would 401, trigger the interceptor, attempt a refresh,
401 again — forever. The refresh client has no interceptors, so failure is terminal and the
user is signed out cleanly.

**Only 401 triggers a refresh, never 403.** A 403 means authenticated-but-not-permitted;
refreshing cannot change that, so treating it like a 401 produces a pointless request and a
confusing sign-out.

**Conditional polling, not a fixed interval.** Upload returns `202 Accepted` and processing is
asynchronous, so without polling a user sees "Queued" forever and assumes the upload broke.
The poll interval is derived from the data: it backs off from 2s to 10s and stops entirely once
every document reaches `READY` or `FAILED`, so an idle dashboard issues no requests.

**4xx responses are never retried.** React Query retries three times by default, which for a
401, 403 or 404 just triples the load and delays the error the user needs to see. Mutations are
never retried at all — a retried upload is a duplicate document, not a recovered request.

**`staleTime: 0` on the post-answer message refetch.** `fetchQuery` honours the global 30s
`staleTime`, so without the override it resolves from cache and returns the message list from
before the question. The answer arrives successfully and never appears on screen. This was
caught by the UI smoke test, not by the type checker.

**Citations are shown for the current session only.** The backend returns citations alongside a
live answer but does not persist them with the message history, so they disappear on reload.
Re-running retrieval to reconstruct them would show passages that did not actually produce the
answer, which is worse than showing none. Persisting citations with each message is the real
fix and belongs in the backend.

**No `Content-Type` header on the upload request.** The browser must set it itself so it can
add the multipart boundary. Setting it manually produces a boundary-less header and the server
rejects the request.

---

## Reference documentation

- [Spring AI 2.0 reference](https://docs.spring.io/spring-ai/reference/) — RAG, advisors, vector stores
- [Spring AI on GitHub](https://github.com/spring-projects/spring-ai)
- [Spring Boot 4.1 reference](https://docs.spring.io/spring-boot/index.html)
- [Spring Boot 4.0 Migration Guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide)
- [Spring Security 7 reference](https://docs.spring.io/spring-security/reference/) — lambda DSL is now mandatory
- [Gemini API docs](https://ai.google.dev/gemini-api/docs) · [changelog](https://ai.google.dev/gemini-api/docs/changelog)
- [Gemini embeddings](https://ai.google.dev/gemini-api/docs/embeddings)
- [ChromaDB docs](https://docs.trychroma.com/)
- [Apache Tika](https://tika.apache.org/) · [Flyway](https://documentation.red-gate.com/fd)
- [RFC 9457 — Problem Details for HTTP APIs](https://www.rfc-editor.org/rfc/rfc9457.html)
- [Testing Spring Boot applications](https://docs.spring.io/spring-boot/reference/testing/spring-boot-applications.html)
- [React 19 docs](https://react.dev/) · [Vite guide](https://vite.dev/guide/)
- [Tailwind CSS v4 with Vite](https://tailwindcss.com/docs/installation/using-vite) · [v4 release notes](https://tailwindcss.com/blog/tailwindcss-v4)
- [React Router v8](https://reactrouter.com/) · [TanStack Query](https://tanstack.com/query/latest/docs/framework/react/overview)
- [Axios docs](https://axios-http.com/docs/intro)
- [OWASP: JWT and token storage cheat sheet](https://cheatsheetseries.owasp.org/cheatsheets/HTML5_Security_Cheat_Sheet.html#local-storage)

## Layout

```
ai-report-analyzer/
├── docker-compose.yml          MySQL 8.4 + ChromaDB + backend + frontend
├── .env.example
├── frontend/
│   ├── Dockerfile              node build stage -> nginx runtime
│   ├── nginx.conf              SPA fallback, /api proxy, CSP + cache headers
│   └── src/
│       ├── api/                typed clients mirroring the backend DTOs
│       ├── auth/               in-memory access token, single-flight refresh
│       ├── components/         Layout, Button, StatusBadge, ErrorBanner…
│       ├── hooks/              conditional status polling
│       ├── lib/                Axios instance, RFC 9457 parsing, formatters
│       └── pages/              login, register, documents, detail, chat
└── backend/
    ├── Dockerfile              multi-stage, non-root, container-aware heap
    ├── pom.xml
    └── src/
        ├── main/java/com/surajpillai/reportanalyzer/
        │   ├── config/         properties, SecurityConfig, RagConfig
        │   ├── domain/         JPA entities and enums
        │   ├── repository/     owner-scoped Spring Data repositories
        │   ├── security/       TokenService, CurrentUser, token-type validator
        │   ├── service/        ingestion, RAG, summarization, auth, storage
        │   ├── dto/            request/response records
        │   ├── exception/      typed exceptions + RFC 9457 handler
        │   └── web/            controllers, RateLimitFilter
        └── main/resources/
            ├── application.yml
            └── db/migration/   Flyway — the single source of schema truth
```
