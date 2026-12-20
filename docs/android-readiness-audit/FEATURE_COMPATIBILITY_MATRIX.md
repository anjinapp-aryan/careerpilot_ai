# Feature Compatibility Matrix

Legend: DIRECT REUSE, API ADAPTATION, ANDROID IMPLEMENTATION, BACKEND CHANGE REQUIRED, NOT IMPLEMENTED, NOT VERIFIED. "Android compatibility" assumes the Capacitor route; native Kotlin would need ANDROID IMPLEMENTATION for every UI row. Endpoint detail: API_COMPATIBILITY_INVENTORY.md.

| Feature | Existing Web | Existing API | Android Compatibility | Required Changes | Priority |
|---|---|---|---|---|---|
| Registration | Yes (`/register`) | `POST /api/auth/register` | DIRECT REUSE | Registrants become OWNER today: fix role model first | P0 |
| Login | Yes | `POST /api/auth/login` | BACKEND CHANGE REQUIRED | Needs refresh token; 60 min expiry forces hourly re-login | P0 |
| Forgot password | No | None | NOT IMPLEMENTED | Build reset flow (email) | P1 |
| User profile | Candidate profile/preferences pages | `candidate-profile/*`, `candidate/preferences`; no `/me` | API ADAPTATION | Add `/me`, change password | P1 |
| Dashboard | Yes | `GET /api/dashboard` | DIRECT REUSE | Responsive/touch check | P1 |
| Resume upload | Yes | `POST /api/resumes` multipart 10 MB | API ADAPTATION | Add file-type validation; native file picker | P0 |
| Resume analysis | Yes | `resumes/{id}/analyze`, `/analysis` (blocking up to 120 s) | API ADAPTATION | Long timeouts or async + poll | P1 |
| Resume scoring | Yes | analysis/ATS history endpoints | DIRECT REUSE | None beyond above | P1 |
| Resume download | Optimized versions only | `.../versions/{vid}/download` | API ADAPTATION | Blob+anchor download fails in WebView: native save; no original download, no delete | P1 |
| Job discovery | Yes | `jobs/discovered`, `jobs` | DIRECT REUSE | Pagination styles inconsistent | P1 |
| Job matching | Yes | `jobs/recommended`, `recommendations/*` | DIRECT REUSE | None | P1 |
| Application tracking | Yes (kanban) | `applications/*` | API ADAPTATION | Touch drag sensor; entity bound on POST (security) | P1 |
| Interview preparation | Yes | `interviews`, `story/*` | NOT VERIFIED | Flag state in production unknown | P2 |
| AI agent execution | Yes (`/workflow`) | `POST /api/workflows/run` blocking | BACKEND CHANGE REQUIRED | 202 + poll, idempotency key | P0 |
| Copilot chat | Yes (panel) | `POST /api/copilot/stream` SSE | API ADAPTATION | Heartbeat, event ids; refetch on drop | P1 |
| Human approval | Yes | `workflows/{id}/resume` | BACKEND CHANGE REQUIRED | Push notification on INTERRUPTED; reconcile on timeout | P0 |
| Notifications | No | None | NOT IMPLEMENTED | FCM token endpoint + sender | P1 |
| Subscription/payment | No | None found | NOT IMPLEMENTED | Not needed unless monetized (Play Billing if so) | P3 |
| Account deletion | No | None | NOT IMPLEMENTED | In-app + web deletion page (Play requirement) | P0 |
| Settings | Preferences dialogs | `candidate/preferences` | DIRECT REUSE | None | P2 |
| Admin / operations | OWNER/ADMIN pages | `admin/*`, diagnostics | NOT RECOMMENDED for mobile | Exclude from mobile MVP; fix role/permitAll first | P0 (security) |
| Career Journey, Missions, Offers, Companies | Yes | respective endpoints | DIRECT REUSE | Several are dark behind flags: NOT VERIFIED in production | P2 |

No row is marked implemented without a matching web page or endpoint found in the frontend/backend audits.
