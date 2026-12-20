# Executive Summary - Android Readiness Audit

Audit-only. No application code, infrastructure or git state was changed except new files in this directory. Date: 2026-12-20.

1. **Compatible with Android development?** Yes, architecturally. Core flows are stateless Bearer-JWT REST plus one SSE stream; both Capacitor and native Kotlin can consume them.
2. **Can the existing backend support both platforms?** Yes for core flows, after changes. 301 endpoints exist; the API is not ready to ship against as-is (no refresh, blocking workflows, no push, no account deletion).
3. **Retain the web app?** Yes. No change to web is required by Android; most recommended backend changes also benefit web.
4. **Avoid backend duplication?** Yes. Agents stay in Python behind Spring Boot; Android never talks to agent-service.
5. **Recommended approach:** Capacitor 9 wrapping the existing React app (385/500 vs 314/500 for native; judgment scores). Reason: reuses ~118 TSX files, about 5-8 vs 16-24+ person-weeks. Needs a week-1 real-device spike (SSE, file picker, TalkBack) - not yet verified.
6. **Mandatory changes:** refresh/logout/revocation; role-model fix; lock open endpoints; async workflow start; FCM push; account deletion and password reset; privacy policy; Capacitor build config (absolute API URL, CORS origin, native downloads, secure token storage).
7. **Security blockers:** every registrant is OWNER and passes admin checks; unauthenticated write endpoints (`/api/enterprise/**`, `/api/company-discovery/**`); agent-service unauthenticated and proxied by nginx (live exposure not verified); no token revocation; no brute-force protection by default; likely mass assignment on job/application POST (untested).
8. **Additional infrastructure:** none beyond FCM (free) and crash reporting; but commit the production TLS config, add MinIO backup, host privacy/deletion pages. No second backend.
9. **Development effort (estimates, solo, ~25 h/week):** backend hardening and mobile APIs about 3-5 person-weeks (my estimate); Capacitor app 5-8; native MVP 16-24, full parity 30-45.
10. **Added operating cost (estimate):** about USD 0-2/month at ~500 users plus USD 25 one-time Play fee. Risks: AI provider quota, possible VM upsize (1 vCPU).
11. **Play blockers:** account deletion (in-app + web), privacy policy + Data safety, closed testing (12 testers, 14 days for personal accounts), AI-content reporting mechanism, target API 36+.
12. **Next phases:** (1) shared backend security hardening, (2) mobile-enabling APIs, (3) device spike, (4) Android MVP, (5) Play readiness. See ANDROID_IMPLEMENTATION_RECOMMENDATION.md.

Verdicts: see PHASE_0_FINAL_AUDIT_REPORT.md. Limits: live Oracle host not verified (probes returned no response); production feature flags unknown; WebView behaviour unverified; no CVE scan.
