# Android Implementation Recommendation

## Recommended approach: Capacitor 9 wrapping the existing React app

Rationale (evidence in ANDROID_TECHNOLOGY_AND_PLAYSTORE_AUDIT.md and FRONTEND_ANDROID_COMPATIBILITY_REPORT.md): about 118 `.tsx` files across 21 pages carry over; the API client and SSE use `fetch` (no `EventSource`), which should work in a modern WebView; backend and web are untouched by the choice. Weighted matrix: Capacitor 385/500, native Kotlin+Compose 314/500 (judgment scores). Native wins only if learning Android or long-term native UX is the primary goal; it needs 16-24 person-weeks for an MVP subset versus about 5-8 for Capacitor (solo developer, about 25 productive hours/week; estimates, not measured).

Caveat: no device or emulator was used. WebView SSE, file picker and TalkBack accessibility must be proven in a week-1 spike before committing.

## Phased roadmap (nothing here is started)

**Phase 1 - Shared backend hardening (prerequisite, benefits web too).** Fix role assignment; authenticate or remove open endpoints; stop public `/agent/`; refresh-token rotation + logout; password reset; account deletion; stop entity binding on POST; restrict global job maintenance endpoints; commit TLS nginx config; enable and fix rate limiting behind the proxy. Add tests that exercise the real SecurityConfig.

**Phase 2 - Mobile-enabling APIs.** 202+poll workflows with idempotency key and reconciliation; FCM device registration and sender; SSE heartbeat/event ids; `/me`; `/app/config` min version; consistent error envelope; original resume download and delete.

**Phase 3 - Device spike (1 week).** Capacitor shell: login, refresh, SSE Copilot, resume upload/download, back button, deep link.

**Phase 4 - Android MVP.** Auth, dashboard, resumes, jobs, applications, Copilot, approvals with push. Exclude admin/operations screens. Secure token storage, native file save, touch-friendly kanban.

**Phase 5 - Play readiness.** Privacy policy URL, Data safety form, deletion web page, AI-content reporting, target API 36+, AAB + Play App Signing, closed test (12 testers, 14 days for personal accounts), crash reporting.

## Estimated effort and cost

Capacitor path about 5-8 person-weeks for Phases 3-5, plus an estimated 3-5 person-weeks for Phases 1-2 backend work (my estimate; not in the workstream reports as a measured figure). Added operating cost estimated USD 0-2/month at about 500 users plus USD 25 one-time Play fee; real cost risks are AI provider quota and a possible VM upsize on 1 vCPU.
