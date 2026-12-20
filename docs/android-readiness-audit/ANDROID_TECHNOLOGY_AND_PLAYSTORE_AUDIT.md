# Android Technology Choice and Google Play Readiness Audit

Audit date: 2026-12-20. Scope: read-only audit; no application code was changed.
Convention: statements I could not confirm from a primary source in this session are marked **NOT VERIFIED**.

## 1. Executive summary

- **Recommendation: Option B (the existing React frontend wrapped with Capacitor 9) for a first Play Store release**, with the backend gaps in section 6 closed first. Native Kotlin + Compose (Option A) is the better long-term craft and learning investment but is roughly 3-4x the effort for a solo developer, with almost no code reuse (the frontend is 118 `.tsx` files, 21 pages, all web-specific).
- Rough effort (solo, part-time-realistic assumptions in section 8): **B = 5-8 person-weeks to a Play production release; A = 16-24 person-weeks for an MVP subset, 30-45 for parity.**
- **Biggest Play blockers are not technology choices.** They are: (1) no in-app account deletion and no web deletion page found in the repo, (2) no privacy policy page found in the repo (Register.tsx only mentions one in text), (3) for a personal developer account, 12 testers opted in for 14 continuous days before production access, (4) AI-chat policy needs an in-app report/flag feature, (5) backend has no push-token endpoint or FCM sender.
- Both options must target API 36 or higher (deadline 2026-08-31 has already passed, so this is a hard requirement now).

## 2. What the existing codebase tells us (evidence)

| Fact | Source in repo | Consequence |
|---|---|---|
| React 18.3 + Vite 5 + TS, Tailwind, React Router 6, TanStack Query 5, zustand 5, axios | `frontend/package.json` | Capacitor wraps this as-is. Compose would rewrite all of it. |
| 21 pages, 118 `.tsx` files, 39 files with `aria-` attributes | `frontend/src` (counted) | Substantial existing UI plus partial accessibility work to reuse under B. |
| JWT stored via zustand `persist` (name `careerpilot-auth`, localStorage); bearer header; 401 triggers logout; **no refresh token endpoint** | `lib/auth.ts`, `lib/api.ts`, CLAUDE.md "Provisioned-but-unused" | A mobile session expires hard; users re-login. Storage is not hardware-backed under B unless changed. |
| `baseURL = VITE_API_BASE_URL ?? 'http://localhost:8080'`; production uses same-origin proxy with `""` | `lib/api.ts` | An app build served from the WebView origin needs an **absolute** API URL. Same-origin fallback does not work inside Capacitor. |
| Copilot SSE uses `fetch` + `ReadableStream` reader (not `EventSource`) with Authorization header, POST `/api/copilot/stream` | `lib/copilotStream.ts` | Reusable verbatim under B if WebView streaming works (needs an on-device spike, **NOT VERIFIED**). Under A, needs OkHttp SSE or a custom parser. |
| CORS allow-list comes from `security.cors.allowed-origins` | `backend/.../SecurityConfig.java` | The app WebView origin must be added under B. Native clients (A) send no Origin and need no CORS change. |
| Resume upload `POST /api/resumes` (multipart), version download `GET /api/resumes/{id}/versions/{versionId}/download`; file input in `Resumes.tsx` | `ResumeController.java`, `Resumes.tsx` | Both options need a file-picker path; downloads need native handling (see section 4). |
| OpenAPI via springdoc 3.0.3 | `backend/pom.xml` | Enables generated Kotlin client for A. |
| No FCM/Firebase/device-token code in backend, frontend, or agent service | grep over `backend/src`, `frontend/src`, `agent-service/app` | Push is net-new work on the backend in both options. |
| No account-deletion endpoint found | grep for delete-account patterns in `backend/src/main/java` | Play blocker (section 6). |
| No `frontend/public` directory, no manifest or service worker | `ls`, grep | PWA/TWA would start from zero as well. |

## 3. Option comparison by criterion

### 3.1 Existing frontend reuse
- **A:** Effectively 0% UI reuse. Reusable: the REST API, the SSE contract, TypeScript types as a spec, and domain knowledge. Every screen is rebuilt.
- **B:** Approximately 90-100% reuse of screens; work is concentrated on mobile adaptation (safe areas, back button, touch targets, layout of dense tables and the dnd-kit Kanban board on small screens).

### 3.2 Learning value
- **A:** High for Android/Kotlin/Compose skills, coroutines/Flow, architecture. Transferable to a native career.
- **B:** Moderate: Gradle, signing, Play Console, Firebase, WebView quirks, plugin authoring. Mostly releases skills rather than UI skills.

### 3.3 Development complexity
- **A:** Greenfield app: DI, navigation, networking, auth, persistence, theming, 21 screens, tests. Highest complexity.
- **B:** Low-moderate. Capacitor 9 requires Node 24+, Android Studio 2026.1.4+, AGP 9.4.1, Gradle 9.8.2, min SDK 26, compile/target SDK 37 (https://capacitorjs.com/docs/updating/9-0, https://capacitorjs.com/docs/main/reference/support-policy). The Vite 5 build toolchain is independent of this. Tooling currency, not code, is the main cost.

### 3.4 Native capabilities
- **A:** Full platform access (biometric, Credential Manager/passkeys, share target, WorkManager, widgets, notification channels, direct Keystore).
- **B:** Covered by official plugins for push, filesystem, preferences, app lifecycle, browser, share, network, status bar; anything else needs a community plugin or a small custom Kotlin plugin.

### 3.5 Maintenance
- **A:** Two UI codebases (web and Android) to keep feature-parity; but fully native updates track AndroidX.
- **B:** One UI codebase. Added burden: a Capacitor major roughly yearly (v8 released 2025-12-08 is already in Maintenance, ends 2027-05-30; v9 is current), plugin version lockstep, and Android WebView behaviour differences. The current npm release of `@capacitor/core` is 9.2.0 (published by npm metadata 2026-12-18).

### 3.6 Testing
- **A:** JUnit/Compose UI tests/Espresso; strong, but you write them all anew.
- **B:** Existing vitest (jsdom/happy-dom) and Playwright e2e suites keep working for web logic; add a small device smoke-test matrix for WebView-specific behaviour (SSE, file picking, back button, keyboard).

### 3.7 Accessibility
- **A:** Compose semantics/TalkBack are first class; effort is within each composable.
- **B:** TalkBack reads WebView content via the DOM accessibility tree; quality depends on the existing ARIA. 39 files already use `aria-`; a TalkBack audit pass is needed (drag-and-drop Kanban and Recharts charts are the likely weak spots; **NOT VERIFIED** on-device).

### 3.8 Offline behaviour
- Product is online-first (AI workflows, live job data). Reasonable minimum: cached last dashboard/jobs and a clear offline banner.
- **A:** Room for caching is idiomatic. **B:** TanStack Query persistence (IndexedDB/localStorage) plus `@capacitor/network` is enough for read-only cache. Neither option should promise offline writes.

### 3.9 Push notifications (FCM)
- Both require a Firebase project, `google-services.json`, Android 13+ `POST_NOTIFICATIONS` runtime permission, a backend token-registration endpoint and an FCM sender (none exist today).
- **B:** `@capacitor/push-notifications` 9.0.2 (MIT) is the official plugin; third-party sources report data-only messages are ignored when the app is killed and no iOS silent push (secondary sources, **NOT VERIFIED** against official docs). Use notification messages, not data-only.
- **A:** Firebase Messaging SDK directly; full control (data messages, channels, WorkManager hand-off).

### 3.10 File picker, resume upload/download
- **A:** Storage Access Framework / Photo Picker via `ActivityResultContracts.OpenDocument`; no broad storage permission; multipart upload via OkHttp; download to app storage then share/open via `FileProvider`.
- **B:** `<input type="file">` inside the Capacitor WebView works with the system picker for the existing `Resumes.tsx` (device-level check required, **NOT VERIFIED**). Downloads of the authenticated `/download` endpoint do not behave like browser downloads: fetch as blob, write with `@capacitor/filesystem`, then open or share (`@capacitor/share`, or community `file-opener` 8.0.1 whose peer range is `>=8.0.0`). Budget a day or two for this flow.

### 3.11 Authentication and token storage
- Current model: bearer JWT, no refresh. Fine for both, but a mobile user will be logged out at expiry.
- **A:** Store token in DataStore encrypted with an Android Keystore key (see open-source audit: `androidx.security:security-crypto` is deprecated). Biometric re-auth via BiometricPrompt optional.
- **B:** zustand persist would put the JWT in WebView localStorage (app-private but not Keystore-encrypted). Capacitor Preferences is SharedPreferences (not encrypted, standard Android behaviour; **NOT VERIFIED** in docs fetched). Acceptable for a short-lived token if risk is accepted and documented; otherwise adopt a Keystore-backed secure-storage plugin after reviewing it.
- Backend gap for both: no refresh-token endpoint. Recommend adding it before a mobile launch; this is a backend change outside this audit's scope.

### 3.12 SSE streaming support
- **A:** `okhttp-sse` (5.5.1 on Maven Central, last updated 2026-10-22) or manual line parsing over a streaming OkHttp response. Works well with background/foreground lifecycle if scoped in a ViewModel.
- **B:** Existing fetch-stream code should work in Chromium-based WebView, but verify: no buffering by intermediaries, battery/background kill behaviour, and cancellation on app pause (**NOT VERIFIED**; spike recommended in week 1).

### 3.13 Google Play compliance
- Same obligations for both (section 5). B adds one: WebView content must satisfy the same policies as native; loading remote code is only an issue if the app downloads executable code, which a bundled web build does not. Remote-served web content in a WebView shell is allowed in principle but not recommended: bundle the assets (**policy nuance NOT VERIFIED**).

### 3.14 Long-term scalability
- **A:** Best ceiling (widgets, wear, large-screen, background work). Lower ceiling risk from WebView performance.
- **B:** Adequate for a dashboard/CRUD/chat product. If the product later needs heavy native features, Capacitor allows incremental native screens, giving a migration path toward A without a rewrite.

## 4. Weighted decision matrix

Scores 1-5 (5 best for that option). Weights sum to 100. Evidence column cites the sections above.

| Criterion | Weight | A: Kotlin+Compose | B: Capacitor | Evidence |
|---|---:|---:|---:|---|
| Existing frontend reuse | 20 | 1 | 5 | 118 tsx files reused vs none (2, 3.1) |
| Dev complexity / time to market | 20 | 2 | 4 | Greenfield 21 screens vs wrap and adapt (3.3, 8) |
| Maintenance burden (solo) | 10 | 3 | 4 | One UI codebase vs two (3.5) |
| Native capabilities | 8 | 5 | 3 | Plugins cover needs; custom plugin for gaps (3.4) |
| Testing leverage | 5 | 3 | 4 | vitest + Playwright suites persist (3.6) |
| Accessibility | 5 | 5 | 3 | TalkBack on WebView unverified (3.7) |
| Push (FCM) | 5 | 5 | 4 | Official plugin exists; kill-state caveat (3.9) |
| File upload/download | 4 | 5 | 3 | Download flow needs custom handling (3.10) |
| Auth/token storage | 5 | 4 | 3 | Keystore-backed vs localStorage (3.11) |
| SSE streaming | 4 | 4 | 4 | Both feasible; B needs on-device spike (3.12) |
| Play compliance effort | 4 | 4 | 4 | Equal obligations (3.13) |
| Offline | 3 | 4 | 3 | Room vs Query persistence (3.8) |
| Long-term scalability | 4 | 5 | 3 | Native ceiling (3.14) |
| Learning value (stated criterion) | 3 | 5 | 2 | Android skills vs release skills (3.2) |
| **Weighted total (out of 500)** | 100 | **314** | **385** | Computed below |

Computation (weight x score, summed in table order): A = 20+40+30+40+15+25+25+20+20+16+16+12+20+15 = 314. B = 100+80+40+24+20+15+20+12+15+16+16+9+12+6 = 385. Scores are my judgment, informed by the cited evidence; they are not measurements.

Sensitivity: B wins unless the weight on frontend reuse and time-to-market together falls below roughly 15 points total, or learning value is weighted above ~35. If the explicit goal is to become an Android developer rather than to ship the product, A wins.

## 5. Alternatives (brief, not deep-dived)

- **PWA / Trusted Web Activity:** The frontend has no manifest, service worker, or `public/` directory today, so it starts from zero. TWA via Bubblewrap can ship a PWA to Play with the least code; web push works but notifications and file handling are weaker than FCM/native, and Play still requires the same policy items. Reasonable as a stepping stone, weaker than B for push and secure storage.
- **Kotlin Multiplatform:** Shares logic, not the existing React UI; only worthwhile if iOS native is a near-term goal. Adds build complexity for a solo dev. Not recommended now.
- **React Native / Flutter:** Both discard the existing DOM-based UI (Tailwind, Recharts, dnd-kit, react-router) and need a rewrite of all screens, with a new language (Dart) for Flutter. React Native reuses TypeScript, hooks and some logic (axios, zustand, TanStack Query) so it is the better of the two, but it is still a full UI rewrite with less payoff than B.

## 6. Google Play requirements (verified unless marked)

| Topic | Finding | Source |
|---|---|---|
| Target API | From 2026-08-31 new apps and updates must target Android 16 (API 36)+. Extension to 2026-11-01 existed; **it has passed**. Existing apps need API 35+ to stay visible to new users on newer devices. | https://developer.android.com/google/play/requirements/target-sdk |
| Format | New apps are published as Android App Bundles. **NOT VERIFIED in this session** (long-standing rule; confirm in Play Console). | - |
| Play App Signing | Required for new apps with AAB; **NOT VERIFIED in this session**. | - |
| Developer account | One-time US$25 fee; government ID and a credit card in legal name may be required; personal accounts must also verify access to an Android device via the Play Console mobile app. | https://support.google.com/googleplay/android-developer/answer/6112435 |
| Account types | Personal vs Organization; organization requires a D-U-N-S number matching your D&B profile. | https://support.google.com/googleplay/android-developer/answer/10788890 |
| Closed testing (personal accounts created after 2023-11-13) | At least **12 testers opted in continuously for 14 days**, then apply for production (review usually up to 7 days). Production stays disabled until met. Organization accounts: exempt per secondary source (**NOT VERIFIED** officially). | https://support.google.com/googleplay/android-developer/answer/14151465 |
| Android developer verification (separate program) | $25 fee for full distribution and government ID; enforcement begins 2026-09-30 in Brazil, Indonesia, Singapore, Thailand, global rollout 2027+. Play developers who completed Play Console verification are treated as verified. Sideloading continues. | https://developer.android.com/developer-verification/guides and https://android-developers.googleblog.com/2026/03/android-developer-verification-rolling-out-to-all-developers.html |
| Privacy policy + Data safety form | Required; form must match behaviour including third-party SDKs (Firebase, Capacitor plugins); declare encryption in transit only if true for all data. Internal-track-only apps are exempt. | https://support.google.com/googleplay/android-developer/answer/10787469 |
| Account deletion | Apps that let users create accounts must offer in-app deletion **and** a web page for deletion requests that does not require reinstalling; answer Data deletion questions in Data safety. Retention exceptions must be disclosed. | https://support.google.com/googleplay/android-developer/answer/13327111 |
| AI-generated content | Apps where AI chat is central must include in-app reporting/flagging of offensive output without leaving the app, and developers should document adversarial-prompt testing. The Copilot qualifies. | https://support.google.com/googleplay/android-developer/answer/14094294 and https://android-developers.googleblog.com/2024/06/enabling-safe-ai-experiences.html |
| User-generated content | Copilot chat is user prompts with AI replies, not content shared between users; whether the UGC policy applies is a judgment call. Google is updating the UGC policy (no details found). **NOT VERIFIED**. Read the live policy before submission. | https://support.google.com/googleplay/android-developer/answer/14554743 |
| Job-search/employment apps | I found no specific Play policy section for job search or employment apps. **NOT VERIFIED.** A 2026-04 notice bars using sensitive health data for employment decisions (not relevant here). Review the full policy list for deceptive behaviour wording, because the product's browser auto-apply features act on third-party sites. | https://support.google.com/googleplay/android-developer/answer/17190352 (not fully read) |
| Payments | Play Billing is required to sell digital features, subscriptions or cloud software inside the app; physical goods/services exempt. **CareerPilot currently has no payments in repo scope; if paid tiers are ever sold in-app, Play Billing applies.** Steering users to external payment from the app is restricted. | https://support.google.com/googleplay/android-developer/answer/9858738 |
| Permissions declarations | Minimum set expected: `INTERNET`, `POST_NOTIFICATIONS` (Android 13+). Avoid storage permissions by using the system picker. Sensitive permission declarations are not needed for this set (**NOT VERIFIED** against the live permissions policy). | - |
| 16 KB page size | Apps targeting API 35+ must support 16 KB pages on 64-bit devices; updates that don't support it are blocked from **2027-02-01**. Pure Kotlin/Java apps are already compatible; native `.so` files must be rebuilt (AGP 8.5.1+, NDK r28+). Capacitor 9 uses AGP 9.4.1. Check with APK Analyzer for plugin-supplied `.so`. | https://developer.android.com/guide/practices/page-sizes |

## 7. Blockers and risks, ranked

1. **Account deletion (in-app and web)**: not present; backend endpoint plus UI plus public web page required before production review.
2. **Privacy policy URL and Data safety form**: need a hosted page and an inventory of data (resumes are sensitive PII; AI providers receive resume text; Firebase/FCM tokens).
3. **12 testers x 14 days** for a personal account: a calendar-time blocker (at least 2 weeks plus Google review); start recruiting testers during development, or use an organization account (D-U-N-S lead time, **NOT VERIFIED**).
4. **In-app AI report/flag** on Copilot responses, plus a documented red-team test log.
5. **Backend push plumbing** (token table, endpoint, FCM sender) and **refresh-token flow**.
6. **CORS/base URL** for B; **SSE spike** on a real device.
7. Chromium-in-WebView privacy: Data safety must include any analytics added.
8. Policy exposure of auto-apply automation messaging in the listing: describe accurately (human approval gate exists per CLAUDE.md) to avoid deceptive-behaviour review (**risk judgment, NOT VERIFIED against policy text**).

## 8. Effort estimate (solo developer)

Assumptions: one developer, about 25 productive hours per week on this, existing web UI and backend stay as they are, Android Studio/Node toolchain installable, no iOS, no payments, first release covers login, dashboard, jobs, applications, resumes (upload/download), Copilot chat with streaming, push notifications.

| Work package | Option B (weeks) | Option A (weeks) |
|---|---:|---:|
| Project setup, signing, CI build | 0.5 | 1 |
| Mobile adaptation of UI / build all screens | 1.5-2.5 | 8-14 (MVP subset), 20-30 (parity) |
| Auth, token storage, refresh flow (client side) | 0.5 | 1 |
| SSE Copilot | 0.25 (spike + fixes) | 1.5 |
| Resume upload/download | 0.5 | 1 |
| Push (client + backend token/sender) | 1-1.5 | 1-1.5 |
| Account deletion (backend + UI + web page), privacy page | 1 | 1 |
| AI report/flag UI + backend | 0.5 | 0.5 |
| Accessibility pass, device testing | 0.5-1 | 1-2 |
| Play Console setup, listing, Data safety, assets | 0.5-1 | 0.5-1 |
| **Total engineering** | **~5-8** | **~16-24 (MVP) / 30-45 (parity)** |
| Calendar wait: closed test 14 days + review | +2-3 weeks elapsed (parallel, personal account) | same |

Ranges are judgment estimates, not measured; the largest uncertainty for B is WebView behaviour on low-end devices, and for A the number of screens that make the MVP cut.

## 9. Recommended path

1. Week 1: Capacitor 9 spike on one physical device and one emulator: login, SSE stream, resume upload, download, back button. Decide go/no-go on B from that evidence.
2. Build backend prerequisites in parallel (deletion, refresh token, push endpoints, CORS origin).
3. Create the Play developer account immediately and start the 12-tester closed test as soon as a signed AAB exists.
4. Re-evaluate native screens (Compose) only for features where the WebView underperforms, using Capacitor's ability to host native code incrementally.
