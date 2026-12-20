# Frontend Android Compatibility Report

Audit date: 2026-12-20. Scope: `frontend/` (React 18 + Vite + TypeScript), plus the specific backend files that decide whether an Android client (a Capacitor-wrapped web app, or native Kotlin with Jetpack Compose) can use the same backend. This was a read-only audit. No existing file was modified, nothing was committed or deployed, and no secret value was read or printed. `git status` was clean before and after the checks.

Paths are relative to the repository root. Line numbers refer to the current working tree.

---

## 1. Executive summary

The frontend is a pure client-side single-page application. It has no server-side rendering, no cookies, no service worker, and no coupling to the web platform on the backend side. Everything it needs travels over ordinary HTTPS JSON calls, one multipart upload, one blob download, and one `fetch`-based SSE stream, all authenticated with a single bearer token. That is close to the best case for adding a second client.

**Both Android routes are technically viable on the existing backend, and neither needs a new API.** Both need a small number of backend or configuration changes, listed in section 13.

The findings that matter most, in order of consequence:

1. **No refresh-token flow exists.** Access tokens live 60 minutes, `/api/auth/*` exposes only `register` and `login`, and the frontend logs the user out on any 401. On a phone this means a forced re-login every hour. It is the largest product-level blocker for a mobile app (section 4.2).
2. **CORS will reject a Capacitor WebView** unless the backend allow-list is extended with the WebView's origin. CORS is exact-match with no patterns (section 7.2).
3. **The API base URL is compiled in at build time** from `VITE_API_BASE_URL`, and the localhost fallback is wrong on a device. A Capacitor build must set it to the public backend URL (section 5).
4. **The token is stored in `localStorage`** (zustand `persist`). Acceptable inside a Capacitor WebView, but not Keystore-backed. A native app would use encrypted storage (section 4.3).
5. **The Copilot SSE stream is a `fetch` + `ReadableStream` parser,** not `EventSource`. It should work in a current Android System WebView, and the protocol is small enough to reimplement in roughly 40 lines of Kotlin (section 6).
6. **Several UI behaviours rely on desktop-browser conventions**: Blob downloads through a synthetic `<a download>` click (three places), `window.open` for employer links, and a pointer-sensor kanban whose touch behaviour is unverified (sections 7.5, 7.6, 8).

Frontend checks: `npm test` passed (12 files, 119 tests). `npx tsc --noEmit` exited 0 (section 10).

---

## 2. Method and evidence rules

- **VERIFIED** means I read the cited source line, or ran the command and saw the result.
- **ASSUMPTION** means a reasoned inference I did not confirm in source or by execution.
- **NOT VERIFIED** means I did not check it, or could not.
- `CLAUDE.md` was used for orientation only. Where this report relies on a fact, it was re-checked in source.
- No Android toolchain, emulator, Capacitor installation, or device was used. Every statement about how a WebView or native app would *behave* is therefore ASSUMPTION or reasoning from documented platform behaviour, and is labelled as such.

---

## 3. Frontend structure

### 3.1 Stack (VERIFIED, `frontend/package.json`)

| Concern | Library |
|---|---|
| UI | React 18.3, Tailwind 3.4, framer-motion, lucide-react, recharts 3, cmdk, @dnd-kit |
| Routing | react-router-dom 6.27 |
| Server state | @tanstack/react-query 5 |
| Client state | zustand 5 (with `persist`) |
| HTTP | axios 1.7 |
| Build / test | Vite 5, vitest 2 (happy-dom), Playwright 1.48 (e2e, not run) |

`package.json` contains no Capacitor, Cordova, Workbox, or PWA plugin.

### 3.2 Routing and navigation (VERIFIED)

- `frontend/src/main.tsx:25` uses `BrowserRouter`, so URLs are History-API paths (`/jobs`, `/applications`), not hash routes.
- The route table is `frontend/src/App.tsx:40-85`. Public routes: `/login`, `/register`. Everything else sits under a `Private` guard (`App.tsx:27-30`) that only checks that a token exists in the zustand store. Unknown paths redirect to `/` (`App.tsx:84`).
- `AdminOnly` (`App.tsx:33-36`) hides `/admin` and `/operations` unless `role` is `OWNER` or `ADMIN`. Its comment says the backend enforces this independently. I did not verify the backend side, and `CLAUDE.md` says no controller uses `@PreAuthorize`, so treat server-side admin enforcement as NOT VERIFIED.
- Navigation is a sidebar that turns into an off-canvas drawer below the `lg` breakpoint (`components/app-shell/AppShell.tsx:29`, `TopBar.tsx:26`, `hooks/useSidebar.ts`). The nav model is `components/app-shell/nav.ts:36-151`.
- Production hosting needs an SPA fallback: `frontend/vercel.json` rewrites every path to `/index.html`, and `frontend/nginx.conf` uses `try_files $uri /index.html`.

**Android implication (ASSUMPTION):** History-API routing works in a Capacitor WebView because Capacitor serves the bundle from a local origin with an SPA fallback. Opening the app from an external `https://...` link needs Android App Links configuration that does not exist, and the frontend has no deep-link handling (no URL-open listener, no intent handling).

### 3.3 Page inventory

| Route | Component | In nav | Access |
|---|---|---|---|
| `/login` | `Login` | no | public |
| `/register` | `Register` | no | public |
| `/` | `Dashboard` | Dashboard | auth |
| `/mission` | `MissionDashboard` | Career Mission | auth |
| `/resumes` | `Resumes` | Resumes | auth |
| `/resumes/:id/optimize` | `ResumeOptimization` | no (linked from Resumes) | auth |
| `/resumes/:id/intelligence` | `ResumeIntelligence` | no (linked from Resumes) | auth |
| `/jobs` | `Jobs` | Jobs | auth |
| `/jobs/international/dashboard` | `InternationalDashboard` | no (linked from Jobs) | auth |
| `/applications` | `Applications` | Applications | auth |
| `/offers` | `Offers` | Offers | auth |
| `/workflow` | `Workflow` | AI Workflow | auth |
| `/career` | `CareerIntelligence` | no | auth |
| `/recommendations` | `Recommendations` | no | auth |
| `/stories` | `StoryLibrary` | Story Library | auth |
| `/ai-memory` | `AiMemory` | AI Learned About You | auth |
| `/career-journey` | `CareerJourney` | Career Journey | auth |
| `/companies` | `CompanyIntelligenceDashboard` | Company Intelligence | auth |
| `/admin` | `AdminDashboard` | Admin Dashboard | OWNER/ADMIN |
| `/operations` | `OperationsCenter` | Operations Center | OWNER/ADMIN |

`/career` and `/recommendations` are routed (`App.tsx:60-61`) but absent from `NAV_GROUPS` (VERIFIED), so they are reachable only through in-page links or the URL. A feature matrix should not equate nav presence with route presence.

The Copilot is not a route. It is a panel component (`components/copilot/CopilotPanel.tsx`) used from pages.

---

## 4. Authentication and token handling

### 4.1 Flow (VERIFIED)

1. `pages/Login.tsx:43` posts `{email, password}` to `POST /api/auth/login`. `Register.tsx:29` posts to `POST /api/auth/register`.
2. The response fields consumed are `accessToken, userId, orgId, email, role, fullName` (`Login.tsx:44-50`). They match the backend `AuthResponse` record (`backend/src/main/java/ai/careerpilot/api/dto/AuthDtos.java:18-27`), which also carries `tokenType` and `expiresInMinutes`, both ignored by the frontend.
3. `lib/auth.ts:27-43` keeps `{token, user}` in a zustand store with `persist`, under the `localStorage` key `careerpilot-auth` (`auth.ts:39`). `partialize` (`auth.ts:41`) limits persistence to `token` and `user`.
4. `lib/api.ts:20-24` is a request interceptor that attaches `Authorization: Bearer <token>`.
5. `lib/api.ts:26-38` is a response interceptor. A 401 while a token is present calls `expireSession()`, which clears the token and sets a "session expired" flag for a toast. The `Private` guard then redirects to `/login`.

### 4.2 No refresh flow (VERIFIED; blocker for mobile UX)

- `backend/src/main/java/ai/careerpilot/api/AuthController.java:17,28,35` maps only `/api/auth/register` and `/api/auth/login`.
- `backend/src/main/resources/application.yml:657-660` sets `access-token-ttl-minutes: 60` and `refresh-token-ttl-days: 30`. The refresh TTL is configured, but no endpoint uses it. `CLAUDE.md` lists `refresh_tokens` as provisioned-but-unused, and the controller mapping agrees.
- The frontend never attempts a refresh. A token issued at 10:00 stops working at 11:00, and the next call logs the user out.

On a desktop browser an hourly re-login is an annoyance. On a phone, where the app is backgrounded and resumed constantly, it would make the product feel broken. Treat a refresh mechanism as a precondition for a shipped Android app.

### 4.3 Storage security

- VERIFIED: the bearer token sits in `localStorage`, readable by any script in the page. The app renders AI Markdown through its own parser (`components/copilot/Markdown.tsx:7` says it avoids `dangerouslySetInnerHTML`), and a grep for `dangerouslySetInnerHTML` in `frontend/src` found no use. That lowers the XSS exposure of the token.
- ASSUMPTION: inside a Capacitor WebView, `localStorage` is app-private and survives restarts, but it is not Keystore-backed and is lost if the user clears app data. A native app would use EncryptedSharedPreferences or DataStore with a Keystore-wrapped key.
- VERIFIED: there are no cookies and no `withCredentials` in `frontend/src`. Authentication is header-only, which avoids third-party-cookie and `SameSite` problems in WebViews.

### 4.4 Other persisted client state (VERIFIED)

| Key | Location | Content |
|---|---|---|
| `careerpilot-auth` | `lib/auth.ts:39` | token + user |
| `careerpilot-sidebar` | `hooks/useSidebar.ts` | sidebar collapsed flag |
| `careerpilot-theme` | `lib/theme.ts:68` and the inline script in `index.html` | light/dark/system |
| `guided-apply-checklist:<applicationId>` | `components/applications/GuidedApplyBriefPanel.tsx:43-75` | per-device checklist progress |

The Guided Apply checklist is deliberately device-local (its comment says so). A user on both web and Android would not see the same checklist on both. That is a parity gap, not a defect.

---

## 5. API client and base URL

### 5.1 HTTP client (VERIFIED, `frontend/src/lib/api.ts`)

- One shared axios instance. Every call site passes a full path starting `/api/...`, so the base URL is only an origin.
- `baseURL: import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080'` (`api.ts:11`). The `??` is intentional: an empty string means same-origin.
- `timeout: 60_000` (`api.ts:17`).
- The only other reader of the variable is `lib/copilotStream.ts:8`, with the same default. A grep for `import.meta.env` found no others. There is one variable to manage, but it is **read in two files**, which invites drift.

### 5.2 How the value is supplied (VERIFIED)

- `frontend/.env` exists but is **0 bytes** (checked by size only; nothing was printed).
- `frontend/Dockerfile` declares `ARG VITE_API_BASE_URL`, promotes it to `ENV`, then runs `npm run build`, so the value is compiled into the bundle.
- The value used by Vercel production is not visible in the repo. NOT VERIFIED.

### 5.3 Android implication

- A Capacitor build must be produced with `VITE_API_BASE_URL` set to the public backend (production domain per `CLAUDE.md`, not re-verified live). Left unset, the bundle calls `http://localhost:8080`, which on a device is the device itself.
- An empty value (same-origin mode) must not be used, because the WebView origin is the local app origin, not the backend.
- A native app would keep the base URL in Gradle build config with debug/staging/release variants.

### 5.4 Response typing

`frontend/src/types/workflow.ts` (1,349 lines) holds the large shared model set and `types/copilot.ts` (42 lines) the Copilot types. Many other models are declared inline in the lib and page files that use them (`lib/companyIntel.ts`, `lib/storyIntel.ts`, `lib/applicationSubmission.ts`, and so on). Several call sites type response bodies as `any`. The TypeScript types are therefore a useful but incomplete description of the contract (see section 9.2).

---

## 6. Streaming (Copilot SSE)

### 6.1 Frontend implementation (VERIFIED, `frontend/src/lib/copilotStream.ts`)

- Uses `fetch` with `POST`, not `EventSource` (`:36`). The comment at `:22-24` explains why: `EventSource` cannot set an `Authorization` header.
- Headers: `Content-Type: application/json`, `Accept: text/event-stream`, and `Authorization: Bearer ...` when a token exists (`:38-42`).
- Reads `res.body.getReader()` through a `TextDecoder` (`:56-58`), buffers, and splits frames on a blank line `\n\n` (`:68-72`). It does **not** normalise `\r\n`.
- `dispatchFrame` (`:79-110`) handles four event names: `meta` (`conversationId`), `delta` (`text`), `done` (`conversationId`), `error` (`message`). Frames whose data is not valid JSON are skipped silently (`:90-94`).
- A 401 triggers the same session teardown as the axios path (`:47-51`). Cancellation uses an `AbortSignal` (`:32`).
- There is no reconnect or resume. If the stream drops mid-answer, the reader throws and the partial text stays in the UI. How `CopilotPanel` presents that is NOT VERIFIED.

### 6.2 Backend contract (VERIFIED)

- `backend/src/main/java/ai/careerpilot/api/CopilotController.java:45-47`: `POST /api/copilot/stream`, `produces = text/event-stream`, returning an `SseEmitter` with a 180,000 ms timeout (`:35`).
- Request body is `CopilotStreamRequest` (`frontend/src/types/copilot.ts:27-33`): `conversationId?, page?, action?, message?, contextId?`.
- Sibling REST endpoints: `GET /api/copilot/conversations`, `GET /api/copilot/conversations/{id}/messages`, `DELETE /api/copilot/conversations/{id}` (`CopilotController.java:89,94,99`). The frontend calls the first two (`CopilotPanel.tsx:60,145`). I found no frontend caller for the DELETE; the search was not exhaustive.

### 6.3 Android viability

**Capacitor (ASSUMPTION, untested):** `fetch` streaming through `ReadableStream` is supported in current Chromium-based Android System WebView, so the existing parser should work unchanged. Two risks to test on a device: very old or un-updated WebView versions, and response buffering by an intermediate proxy. The web app already streams through the same production path, so buffering is unlikely, but I did not examine the reverse proxy (NOT VERIFIED).

**Native Kotlin (ASSUMPTION):** use OkHttp. `okhttp-sse` is GET-oriented, so a plain streaming POST that reads `response.body.source()` line by line is the lower-risk choice. The protocol is four event names carrying JSON. The effort is in the Compose chat UI and state handling, not the protocol.

---

## 7. Capacitor viability

### 7.1 What works as is

- **Static bundle (VERIFIED).** `vite build` emits static files to `dist` (`frontend/vite.config.ts:25-38`), the normal Capacitor input. Build target is `es2020` (`vite.config.ts:27`).
- **Cookie-free header auth (VERIFIED).** See section 4.3.
- **Mobile-aware shell (VERIFIED).** The shell collapses to a drawer and uses `sm:`/`md:`/`lg:` prefixes widely. `index.html` sets a viewport meta tag.

### 7.2 CORS (VERIFIED; blocker unless the backend changes)

- `backend/src/main/java/ai/careerpilot/security/SecurityConfig.java:82-95`: exact-origin allow-list from `security.cors.allowed-origins` (`CORS_ALLOWED_ORIGINS`, default `http://localhost:5173`, `application.yml:672-673`). The source comment says "no wildcards, no patterns". Allowed headers are only `Authorization, Content-Type, Accept`. Credentials are allowed.
- ASSUMPTION: Capacitor's default Android WebView origin is `https://localhost` (the Capacitor 3+ default). It is configurable, so the exact origin must be confirmed on a real build and then added to `CORS_ALLOWED_ORIGINS`. Without it, every cross-origin request from the WebView fails, including the preflight triggered by the `Authorization` header.
- Capacitor has an optional native HTTP plugin that routes `fetch`/XHR through native code and bypasses CORS. I did not evaluate it. Native-routed requests may not stream, which could break the Copilot. NOT VERIFIED.
- The fix is an environment-variable change, not a code change, but it touches production configuration, which `CLAUDE.md` says to handle carefully.

### 7.3 Cleartext and TLS (ASSUMPTION)

Production is HTTPS. Android 9+ blocks cleartext HTTP by default, so a debug build pointing at `http://10.0.2.2:8080` needs a network-security-config exception, for development only.

### 7.4 File upload

- VERIFIED: `pages/Resumes.tsx:93-98` builds a `FormData` with a single field `file` and posts to `POST /api/resumes`. The hidden picker is `<input type="file" accept=".pdf,.doc,.docx,.txt">` (`Resumes.tsx:138-140`), triggered programmatically. A drag-and-drop zone also exists, irrelevant on a phone.
- ASSUMPTION: Capacitor's Android WebView supports `<input type="file">` via the system document picker. Test with cloud-backed providers (such as Google Drive), which can return slow or virtual files.
- The axios call sets `Content-Type: multipart/form-data` manually (`Resumes.tsx:96`). A native client should let OkHttp set the boundary itself.
- The backend's upload size limit was not checked. NOT VERIFIED.

### 7.5 File download — the weakest area (VERIFIED code, ASSUMPTION behaviour)

Three places create a Blob, an object URL, and click a synthetic `<a download>`:

| File | Lines | What is downloaded |
|---|---|---|
| `pages/ResumeOptimization.tsx` | 123-134 | optimized resume `.docx`/`.txt` from `GET /api/resumes/{id}/versions/{vid}/download?format=` (axios `responseType: 'blob'`) |
| `components/applications/ApplicationDrawer.tsx` | 227-231 | execution-timeline JSON export |
| `pages/AiMemory.tsx` | 430-434 | JSON export of the AI profile |

ASSUMPTION: in an Android WebView, a synthetic `<a download>` click on a `blob:` URL is not handled like a desktop browser download. Without native handling, nothing visible happens or the file is not saved anywhere the user can find. The usual remedy is to write the bytes with the Capacitor Filesystem plugin and open or share them. The resume download is a core feature, so this needs real work. In native Kotlin it is a straightforward `MediaStore` or Storage Access Framework write.

### 7.6 Other browser-only APIs (VERIFIED by grep of `frontend/src`)

| API | Where | Android risk |
|---|---|---|
| `navigator.clipboard.writeText` | `GuidedApplyBriefPanel.tsx:80`, `workflow/StageDetailPanel.tsx:64` | Likely works (secure context). Both have failure handling (`GuidedApplyBriefPanel.tsx:83`). A Clipboard plugin is the robust option. |
| `window.open(url, '_blank', 'noopener,noreferrer')` | `GuidedApplyBriefPanel.tsx:110` (employer apply link) | In a WebView this may navigate inside the app or do nothing. Route to the system browser. The URL is already restricted to http/https (`:27-40`). |
| `window.matchMedia` | `hooks/useMediaQuery.ts:7,12`, `lib/theme.ts:9,82` | Fine. |
| `localStorage` | auth, sidebar, theme, checklist | Fine (section 4.3). |
| `document` key listeners | `CommandPalette.tsx:39`, `ui/dialog.tsx:26`, `ui/drawer.tsx:31` | The ⌘K shortcut (`TopBar.tsx:38-43`) has no touch equivalent, but the search button beside it is visible below `md`. |
| Portals into `document.body` | `CommandPalette.tsx:171`, `ui/dialog.tsx:65`, `ui/drawer.tsx:70`, `ui/toast.tsx:125` | Fine. |

Not found anywhere in `frontend/src`: `sessionStorage`, `indexedDB`, `WebSocket`, `EventSource`, `serviceWorker`, geolocation, camera, push. The "Notification center" (`NotificationCenter.tsx:10`) is a placeholder; its own comment says the backend has no notifications endpoint.

### 7.7 Assets and network dependencies (VERIFIED)

`index.html` loads **Inter from Google Fonts** at runtime. Offline or on a restricted network, text falls back to the system font. For a store-quality build, bundle the font. Low severity.

### 7.8 PWA / service worker (VERIFIED)

There is no `public/` directory, no web app manifest, no service worker, and no PWA plugin. A grep for `manifest|workbox|service-worker|capacitor|cordova` in `frontend` (excluding `node_modules`) found nothing relevant. The app is not installable as a PWA and has no offline support. A Trusted Web Activity wrapper of the live site would first need a manifest and Digital Asset Links; I did not assess it further, since it would give a less native feel than Capacitor.

### 7.9 Deep links (VERIFIED absent; ASSUMPTION on remedy)

No deep-link or app-URL handling exists. Links from email or elsewhere would open in the browser unless Android App Links (`assetlinks.json` on the domain) are configured and the app routes the incoming URL through React Router.

### 7.10 Capacitor verdict

**Viable and the fastest route to a working Android app, with moderate effort.** The work is: build with the right base URL, extend CORS, handle downloads, route external links to the system browser, bundle the font, and obtain a refresh-token mechanism. The UI is largely reusable because it is already responsive. The long-term costs are WebView-quality ergonomics on dense pages (Jobs, Applications kanban, Mission, Dashboard; not visually verified) and WebView performance on low-end devices (NOT VERIFIED).

---

## 8. Responsive design assessment

- VERIFIED: responsive Tailwind utilities are used across the shell (`AppShell.tsx:29,61`, `TopBar.tsx:21-51`, `Breadcrumbs.tsx:15`). The content container is `max-w-[1400px]` with `px-4 py-6 md:px-8 md:py-8` (`AppShell.tsx:61`).
- VERIFIED: the Applications kanban uses `@dnd-kit` with only a `PointerSensor` and a 6 px distance constraint (`pages/Applications.tsx:121`). There is no `TouchSensor` and no long-press activation. ASSUMPTION: on a touch screen, dragging a card competes with vertical scrolling, so a phone user may be unable to move cards reliably. Needs a device test and probably a touch-specific activation constraint.
- NOT VERIFIED: actual rendering at phone widths (no browser or emulator was run). Wide tables (admin, operations, offers comparison, company comparison) are the likeliest overflow problems.

---

## 9. Native Kotlin + Jetpack Compose viability

### 9.1 What must be rebuilt

Essentially all presentation and client logic:

| Layer | Rebuilt? | Notes |
|---|---|---|
| HTTP client | Yes | Retrofit/Ktor/OkHttp with a bearer interceptor and a 401 handler, mirroring `api.ts:20-38`. 60 s timeout parity. |
| Auth/session | Yes | Secure token store. No refresh endpoint exists, so the hourly-expiry problem applies equally. |
| DTO models | Yes | One Kotlin class per response. The frontend references about 195 distinct `/api/` literals (section 11); an MVP needs a fraction. |
| SSE parser | Yes | About 40 lines (section 6.3). |
| Screens + navigation | Yes | About 19 pages. Compose Navigation with a bottom bar. |
| Charts | Yes | `recharts` has no Compose equivalent. |
| Kanban drag-and-drop | Yes | Compose drag gestures. |
| Markdown | Yes | `components/copilot/Markdown.tsx` is a custom parser; Compose needs a Markdown renderer. |
| Resume upload | Yes, simple | `ActivityResultContracts.OpenDocument` + OkHttp multipart field `file`. |
| Resume download | Yes, simple | `MediaStore` or SAF write. |
| Theming | Yes | Tailwind tokens (`tailwind.config.js`, `index.css`) re-expressed as a Material 3 theme. |

### 9.2 What is reusable

- **The API contract.** The backend is unchanged, and the frontend's call sites are the best available catalogue of which endpoints, methods, and payloads are actually used.
- **TypeScript types as a starting point for Kotlin models, not a source of truth.** Many are partial or loosely typed, and some note backend field quirks (for example `filename` in lowercase, `types/workflow.ts:13`). A generated OpenAPI document would be safer. `SecurityConfig.java` permits `/v3/api-docs/**`, but per `CLAUDE.md` Swagger is disabled in the production profile, and whether the spec is complete was NOT VERIFIED.
- **Business rules** the backend already centralises (for example `deriveDisplayStatus`, per `CLAUDE.md`), so the UI need not re-derive them.
- The component tests document expected behaviour but are React-specific.

### 9.3 Native verdict

**Viable and likely the better long-term product, at several times the effort of Capacitor,** because the UI is rebuilt from scratch. It is justified if mobile-first UX, push notifications, secure storage, or offline behaviour are goals. It does not remove the refresh-token gap.

---

## 10. Checks executed

All run from `frontend/`. `node_modules` was already present, so nothing was installed.

| Check | Command | Result |
|---|---|---|
| Unit/component tests | `npm test` (`vitest run`) | **Executed, passed.** 12 files, 119 tests, 0 failures, about 4.3 s. |
| Type check | `npx tsc --noEmit` | **Executed, passed.** Exit 0, no diagnostics. |
| Playwright e2e | `npm run test:e2e` | **Skipped.** Needs a running stack and browser; the audit rules forbade starting services. |
| Production build | `npm run build` | **Skipped.** It writes to `dist/`, an existing directory. |
| Lint | n/a | No lint script is configured. |
| Git cleanliness | `git status --short` | Clean before and after the checks. |

Coverage note (VERIFIED from the file list): tests cover Guided Apply, job badges, recommended jobs, submission panels, execution evidence, auth error mapping, and AI Memory. Nothing tests `lib/api.ts`, `lib/copilotStream.ts`, `lib/auth.ts`, or any upload/download path. Those are the parts most relevant to an Android port, so a green suite says little about them.

---

## 11. Inventory for the feature matrix

### 11.1 Endpoints referenced by the frontend

Extracted by grepping `/api/...` string literals in `frontend/src`. `{x}` is a path variable. This is the set the **frontend references**, not the backend's full surface. Methods are those observed at call sites.

**Auth:** `POST /api/auth/login`, `POST /api/auth/register`

**Dashboard, missions, strategy:** `GET /api/dashboard`; `GET|POST /api/missions`, `PUT /api/missions/{x}`; `POST /api/strategy/generate`, `GET /api/strategy/{x}`, `PUT /api/strategy/action/{x}/complete`; `POST /api/orchestrator/run/{x}`, `GET /api/orchestrator/status/{x}`; `GET /api/countries`, `GET /api/countries/{x}/career-fit`; `GET /api/career-timeline`

**Resumes:** `GET|POST /api/resumes` (POST multipart field `file`); `GET /api/resumes/intelligence/dashboard`; `GET /api/resumes/{x}/status|analysis|history`, `POST /api/resumes/{x}/analyze`; `GET /api/resumes/{x}/versions`; `GET /api/resumes/{x}/versions/{x}/download?format=docx|txt` (blob); `GET /api/resume/ats/history`, `GET /api/resume/tailored/history`

**Workflows (LangGraph):** `GET /api/workflows`, `POST /api/workflows/run`, `GET /api/workflows/{x}`, `POST /api/workflows/{x}/resume`; `GET /api/workflow/applications/{x}/lifecycle|timeline`; `GET /api/workflow/correlation/{x}` plus `/summary|/graph|/events`; `GET /api/workflow/diagnostics/correlation/{x}`; `GET /api/workflow/analytics|career-intelligence|career-learning|executive/decisions|career-goal/supported-goals`; `POST /api/workflow/career-goal/recompute|plan`

**Jobs:** `GET|POST /api/jobs`; `GET /api/jobs/discovered|recommended|pool|by-ids|search/semantic|discovery/lake/status`; `POST /api/jobs/discovery/run`; `GET /api/jobs/{x}/relevance|enrichment`; `POST /api/jobs/{x}/explain`; `POST /api/jobs/telemetry`; `GET /api/jobs/international/countries|dashboard|intelligence/{x}`; admin-triggered: `POST /api/jobs/embeddings/backfill|enrich/backfill|dedup/backfill`

**Candidate profile and preferences:** `GET /api/candidate-profile|candidate-profile/history`, `POST /api/candidate-profile/rebuild`; `GET|PUT /api/candidate/preferences`

**Recommendations:** `GET /api/recommendations`, `/must-apply`, `/human-review`, `/audit`, `/feedback`, `/behavior-profile`; `POST /api/recommendations/{action}`; `POST /api/recommendations/behavior-profile/rebuild`

**Applications:** `GET|POST /api/applications`; `GET /api/applications/cards`; `GET|PATCH /api/applications/{x}`; `POST /api/applications/bulk`; `GET /api/applications/{x}/guided-apply-brief|execution-evidence`; `GET|POST /api/application-submission`, `GET /api/application-submission/queue|{x}|{x}/status|{x}/history`, `POST /api/application-submission/{x}/report-submitted`; `GET /api/application-package/{x}`, `/history`, `/validation`, `/compare/{x}`, `POST /api/application-package/{x}/generate`; `GET /api/application-review/{x}`, `/history`, `/quality`, `POST /api/application-review/{x}/run`

**Execution:** `GET /api/execution/pending`; `POST /api/execution/approve/{x}`, `POST /api/execution/reject/{x}` (verbs confirmed at `ExecutionApprovalsPanel.tsx:50-51`); `GET /api/execution/executions/{x}/detail|explain|timeline|timeline-export|evidence`; `POST /api/execution/executions/{x}/retry-now|cancel|manual-review`; `POST /api/execution/validate-page` (admin panel)

**Interviews, stories, offers, companies, memory:** `GET /api/interviews`; `GET /api/story`, `/story/{x}`, `/story/categories|analytics|search`; `POST /api/story/generate|recommend`, `POST /api/story/{x}/improve|rate`; `GET|POST /api/offers`, `GET /api/offers/compare`; `GET /api/company/search|statistics|fit|compare|{x}|{x}/timeline|{x}/interview-intelligence|{x}/hiring-intelligence|{x}/technology-taxonomy`; `GET|POST /api/career-memory`, `GET /api/career-memory/summary|timeline`, `POST /api/career-memory/{x}/confirm|forget`; `GET /api/intelligence/optimization`; `GET /api/daily-discovery/summary|analytics`, `POST /api/daily-discovery/run`

**Copilot:** `POST /api/copilot/stream` (SSE); `GET /api/copilot/conversations`; `GET /api/copilot/conversations/{x}/messages`

**Admin / diagnostics / operations (OWNER/ADMIN pages; a mobile MVP can omit):** `/api/admin/stats/{provider-health|discovery|skill-heatmap|salary-intelligence|duplicates}`, `/api/admin/retention/{status|run}`, `/api/ai/providers`, `/api/enterprise/connectors` (+ `/statistics`, `/sync-all`, `/sync-failed`, `/{x}/sync`, `/{x}/enable|disable`), and roughly 40 `/api/diagnostics/*` endpoints (`ai`, `browser`, `observability`, `match-cache`, `operations/{summary|fleet|queues}`, `autopilot*`, `daily-discovery*`, `job-providers/*`, `application-*`, `workflow-dead-letter`, and others).

Ignore these test-fixture artefacts that matched the grep: `/api/application-submission/session-1/report-submitted`, `/api/applications/app-123/guided-apply-brief`, `/api/career-memory/m1/*`.

### 11.2 Unauthenticated backend paths (VERIFIED, `SecurityConfig.java:62-73`)

`/api/auth/**`, `/api/ai/health`, `/api/ai/stats`, `/api/diagnostics/**`, `/api/enterprise/**`, `/api/company-discovery/**`, `/actuator/health`, `/actuator/info`, and the Swagger paths. So the diagnostics and enterprise-connector endpoints that the admin UI uses are reachable without a token. This is a pre-existing backend observation outside the scope of an Android audit. It is recorded because a mobile app that included admin screens would inherit it.

### 11.3 Suggested mobile MVP slice (RECOMMENDATION)

Login/register, Dashboard, Resumes (upload, list, analysis, download), Jobs (recommended and discovered, apply link), Applications board, Copilot, Career Mission. Defer Admin, Operations, Company Intelligence, Workflow trace explorer, Recommendations audit, Story Library, and Offers compare.

---

## 12. Consolidated lists

### 12.1 VERIFIED FACTS

1. The frontend is a client-only React SPA using `BrowserRouter` (`main.tsx:25`).
2. Auth is a bearer token in `localStorage` key `careerpilot-auth` (`lib/auth.ts:27-43`); no cookies or `withCredentials` anywhere.
3. The backend issues 60-minute access tokens and exposes only `login`/`register`; there is no refresh endpoint (`application.yml:657-660`, `AuthController.java:28,35`).
4. Any 401 logs the user out with no retry or refresh (`lib/api.ts:26-38`, `copilotStream.ts:47-51`).
5. The base URL comes from `VITE_API_BASE_URL` at build time, defaulting to `http://localhost:8080`, read in both `api.ts:11` and `copilotStream.ts:8`; `frontend/.env` is empty.
6. Copilot streaming is `fetch` + `ReadableStream` with a hand-written SSE parser and four events; the backend uses `SseEmitter` with a 180 s timeout.
7. Backend CORS is exact-origin only, default `http://localhost:5173`, headers `Authorization, Content-Type, Accept` (`SecurityConfig.java:82-95`).
8. Resume upload is multipart field `file` to `POST /api/resumes` (`Resumes.tsx:93-98`).
9. Three Blob-URL synthetic-anchor downloads exist (`ResumeOptimization.tsx:123-134`, `ApplicationDrawer.tsx:227-231`, `AiMemory.tsx:430-434`).
10. Other browser-only APIs: `navigator.clipboard` (2 places), `window.open` (1), `matchMedia`, `localStorage`, document key listeners, `document.body` portals.
11. No PWA manifest, service worker, `public/` directory, Capacitor, or Cordova.
12. `vercel.json` is an SPA rewrite plus cache and security headers.
13. `index.html` loads Google Fonts at runtime and runs an inline `localStorage` theme script.
14. The kanban uses `PointerSensor` only (`Applications.tsx:121`).
15. `npm test`: 12 files, 119 tests passed. `npx tsc --noEmit`: exit 0.

### 12.2 ASSUMPTIONS

1. Capacitor's Android WebView origin is `https://localhost` by default and must be confirmed from a real build.
2. Current Android System WebView supports `fetch` response streaming, so the SSE parser works unchanged.
3. A synthetic `<a download>` on a `blob:` URL does not save a file in a WebView without native help.
4. `window.open` in a WebView does not reliably open the system browser.
5. WebView `localStorage` persists across restarts but is not Keystore-protected.
6. The production reverse proxy does not buffer `text/event-stream`.
7. Enabling Capacitor's native HTTP plugin globally may break streaming.
8. Cloud-backed pickers in the WebView file chooser may be slow or return virtual files.
9. Android App Links would be needed for URL-based entry into the app.
10. A pointer-only dnd-kit sensor conflicts with touch scrolling.

### 12.3 NOT VERIFIED

- Any behaviour on a real device or emulator.
- Visual layout at phone widths.
- Whether backend admin endpoints enforce roles server-side.
- The backend multipart upload size limit and accepted MIME types.
- Whether `/v3/api-docs` yields a complete OpenAPI spec for Kotlin model generation.
- The `VITE_API_BASE_URL` value in the Vercel project, and live availability of the production domain.
- How `CopilotPanel` presents a mid-stream disconnect.
- Playwright e2e results and a production build (deliberately not run).

---

## 13. Recommendations

Ordered by how much they unblock. These are recommendations only; nothing was changed.

**Backend, required for either route**

1. **Add a refresh-token flow** (`POST /api/auth/refresh`, rotating refresh tokens, revocation on logout). The `refresh_tokens` table and the 30-day TTL setting already exist, so scaffolding is partly in place. Without it, a shipped Android app logs users out hourly. This is the highest priority.
2. **For Capacitor, add the WebView origin to `CORS_ALLOWED_ORIGINS`** after confirming it from a real build. Treat it as a production configuration change, and consider a staging backend first.
3. If push notifications or deep links are goals, plan their backend pieces (device-token registration, a notifications endpoint) separately. None exist today.

**Capacitor route (fastest)**

4. Build with `VITE_API_BASE_URL` set explicitly, and consolidate the two reads of that variable into one module.
5. Replace the three blob-download sites with one `saveAndShare(blob, filename)` helper using Capacitor Filesystem and Share on native, and the current anchor approach on web.
6. Route `window.open` and external employer links through the Capacitor Browser plugin, and use a Clipboard plugin for copy actions.
7. Move the auth token to a Keystore-backed secure-storage plugin behind zustand's `persist` storage interface, so call sites do not change.
8. Bundle the Inter font locally, add a touch sensor or long-press activation to the kanban, and walk every page at 360-412 px width.
9. Test the Copilot stream on at least one low-end and one current device before committing to this route.

**Native Kotlin route**

10. Generate Kotlin models from an OpenAPI document, not from the TypeScript types, after a small spike confirms the backend can produce a complete spec.
11. Start with the MVP slice in section 11.3 plus the Copilot (plain streaming POST, section 6.3), and defer all admin and diagnostics screens.

**Choosing between them**

12. If the goal is an Android app soon with the existing feature set, choose Capacitor and budget time for items 1, 2, and 4-9. If the goal is a mobile-first product with secure storage, background work, and native UX, choose Kotlin/Compose and accept a much larger rebuild. Either way, item 1 comes first.
