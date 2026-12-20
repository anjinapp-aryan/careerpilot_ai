# Open-Source Reuse Audit for the CareerPilot AI Android App

Audit date: 2026-12-20. Method: GitHub REST API (licence, last push, latest release), npm registry (`npm view`), Maven Central and Google Maven index files, plus official documentation pages. Figures below are what those endpoints returned on the audit date. Anything not confirmed is marked **NOT VERIFIED**. Nothing here is a recommendation to add a dependency by default: the "Decision" column says when a library earns its place.

Legend: **Adopt** = justified for the chosen path; **Conditional** = only if a stated need materialises; **Skip** = not needed or better alternative.

Scope reminder: the recommended path (see the technology audit) is Option B, Capacitor. Native-library rows apply to Option A, or to a custom Capacitor plugin.

## 1. Capacitor and official plugins (Option B)

| Library | Licence | Latest / activity (verified) | Compatibility | Security / adoption | Integration cost | Decision |
|---|---|---|---|---|---|---|
| `@capacitor/core`, `@capacitor/android`, CLI | MIT | 9.2.0, npm modified 2026-12-18; GitHub `ionic-team/capacitor` pushed 2026-12-18, release 9.2.0 on 2026-12-11, about 17.3k stars | v9: min Android 8.0 (API 26), compile/target SDK 37, Node 24+, Android Studio 2026.1.4+, AGP 9.4.1, Gradle 9.8.2. v8 is in Maintenance (ends 2027-05-30). Sources: https://capacitorjs.com/docs/main/reference/support-policy, https://capacitorjs.com/docs/updating/9-0 | Large adoption (stars). Requires R8 release testing; no vulnerability scan was run (**NOT VERIFIED**) | Low: add as a wrapper around the existing Vite build | **Adopt** (pick v9; v8 is already in maintenance) |
| `@capacitor/push-notifications` | MIT | 9.0.2, npm modified 2026-12-18 | Needs `google-services.json` and Firebase; secondary sources say data-only messages are not delivered when the app is killed (**NOT VERIFIED** officially) | Official plugin | Medium, driven by backend FCM work, not the plugin | **Adopt** when push is in scope |
| `@capacitor/preferences` | MIT | 9.0.2 | Key-value storage, not documented here as encrypted (**NOT VERIFIED**) | Official | Low | **Conditional**: acceptable for non-secret settings; do not treat as a secure token store without review |
| `@capacitor/filesystem` | MIT | 9.0.0 (2026-12-01) | Needed to save authenticated downloaded resume blobs | Official | Low-medium | **Adopt** if in-app resume download is in scope |
| `@capacitor/app` | MIT | 9.0.2 | Back button handling, lifecycle (pause/resume to cancel SSE) | Official | Low | **Adopt** (back button handling is effectively mandatory for a good Android feel) |
| `@capacitor/browser` | MIT | 9.0.2 | Opens external job links in Custom Tabs | Official | Low | **Adopt** (the product links to external employer pages) |
| `@capacitor/share`, `@capacitor/network`, `@capacitor/status-bar`, `@capacitor/splash-screen`, `@capacitor/keyboard` | MIT | 9.0.x (keyboard 9.0.0) | v9 System Bars default `insetsHandling: 'native'` (no CSS safe-area variables injected); splash fade default changed to 0 | Official | Low | **Conditional**: add each only when a concrete need appears (share for downloads, network for offline banner) |
| `@capawesome/capacitor-file-picker` (community) | MIT | 9.0.0, npm modified 2026-12-14 | Peer `@capacitor/core >=9.0.0` | Third party; no official `@capacitor/file-picker` exists on npm (404) | Low | **Skip first**: test the plain `<input type="file">` in the WebView; add only if it fails on target devices |
| `@capacitor-community/file-opener` (community) | MIT | 8.0.1, npm modified 2026-12-20 | Peer `>=8.0.0` (accepts 9) | Third party | Low | **Conditional** for opening downloaded PDFs/DOCX |
| Secure token storage plugin (any) | - | Not evaluated | - | **NOT VERIFIED**: I did not review any specific Keystore-backed Capacitor plugin | - | **Conditional**: evaluate maintainers, last release and licence before adopting any |

Licence on `ionic-team/capacitor-plugins` returned no SPDX id from GitHub's API (`None`); each plugin package on npm reported MIT (**the repo-level licence file was not inspected**).

## 2. Native Android libraries (Option A, or custom plugin code)

| Library | Licence | Latest / activity (verified) | Notes: compat, security, adoption | Integration cost | Decision |
|---|---|---|---|---|---|
| Retrofit | Apache-2.0 | GitHub pushed 2026-12-20; latest release 3.0.0 on 2025-05-15 (about 19 months old); Maven latest 3.0.0; about 43.9k stars | Mature, stable API; slow release cadence but repo active | Low | **Adopt for A** |
| OkHttp | Apache-2.0 | GitHub pushed 2026-12-20, about 47.1k stars; Maven latest 5.5.1, lastUpdated 2026-10-22 | De facto Android HTTP client; TLS and certificate pinning support (pinning is a risk if certs rotate on the Oracle host; **use with care**) | Low | **Adopt for A** |
| `okhttp-sse` | Apache-2.0 (same project) | Maven 5.5.1 (2026-10-22), shipped with OkHttp | Server-Sent Events client; the API's stability label (experimental or not) was **NOT VERIFIED** | Low-medium: parse the existing `meta`/`delta`/`done`/`error` events like `copilotStream.ts` | **Adopt for A** (Copilot streaming) |
| kotlinx.serialization | Apache-2.0 | Release 1.13.0 on 2026-11-11; pushed 2026-12-18; about 6k stars | First-party Kotlin; pairs with Retrofit converter | Low | **Adopt for A** (preferred over Moshi) |
| Moshi | Apache-2.0 | Pushed 2026-12-14; GitHub latest-release endpoint returned nothing, so release cadence **NOT VERIFIED** | Reflection or codegen based | Low | **Skip** if kotlinx.serialization is used |
| Hilt | Apache-2.0 (Dagger project) | Dagger release `dagger-2.61` on 2026-12-02; pushed 2026-12-19; Maven `hilt-android` 2.61 | Compile-time DI; heavier build (KSP/kapt) | Medium | **Conditional**: reasonable for a larger app; Koin or manual DI is lighter for a solo MVP |
| Koin | Apache-2.0 | GitHub release 4.2.2 on 2026-06-15; Maven shows 4.3.0-Beta1 (2026-11-04); pushed 2026-12-18 | Runtime DI, simple | Low | **Conditional**: pick one of Hilt/Koin, not both |
| Room | Apache-2.0 (AndroidX) | Google Maven index lists 2.8.5 as the last entries; whether a newer major exists was **NOT VERIFIED** | Needs only if you cache lists/offline data | Medium | **Conditional**: only if offline caching is a requirement; otherwise skip |
| DataStore (preferences) | Apache-2.0 (AndroidX) | Last listed 1.4.0-alpha01; stable 1.3.0 | Small settings/token storage (token must be encrypted separately) | Low | **Adopt for A** if storing preferences |
| Navigation Compose | Apache-2.0 (AndroidX) | Last stable listed 2.10.2 | Standard for Compose | Low | **Adopt for A** |
| Jetpack Compose Material 3 | Apache-2.0 (AndroidX) | Last stable listed 1.5.0 (1.6.0 alphas exist) | Standard UI toolkit | n/a | **Adopt for A** |
| Coil | Apache-2.0 | Release 3.7.0 on 2026-12-08; pushed 2026-12-20; about 12k stars | Compose image loading; only needed if showing remote logos/avatars | Low | **Conditional** |
| WorkManager | Apache-2.0 (AndroidX) | Last listed 2.12.0 (stable) | Deferred/guaranteed background jobs (e.g. upload retry) | Low-medium | **Conditional**: not needed for MVP |
| Firebase Cloud Messaging | Google SDK terms (proprietary SDK, not OSS) | Version **NOT VERIFIED** this session | Required for push on Play devices; Data safety form must reflect Firebase data use | Medium | **Adopt** if push is in scope (also underlies the Capacitor push plugin) |
| `androidx.security:security-crypto` (EncryptedSharedPreferences/MasterKey) | Apache-2.0 | **Deprecated**: the Jetpack release page states the library and `-ktx` are deprecated and no further versions will ship; a third-party source dates the deprecation to April 2025 (**NOT VERIFIED** date). Final listed version 1.1.0 | Official guidance points to platform APIs: `SharedPreferences` plus `KeyGenerator` with the AndroidKeyStore provider | Medium if hand-rolled | **Skip for new work**; use Keystore-wrapped encryption (e.g. DataStore plus an AES-GCM key held in Keystore). A community fork exists (`dev.spght:encryptedprefs-core`), unreviewed: **do not adopt without a review of its maintainers and security posture** |
| Credential Manager (passkeys / Google sign-in) | Apache-2.0 (AndroidX) | Last stable listed 1.6.0 (1.7.0 alphas exist) | Only useful if the backend adds passkey or Google sign-in; the backend today uses email/password JWT | Medium-high (backend work) | **Skip for MVP** |
| Play Integrity API | Google API terms | Default quota 10,000 requests/day across installs, increasable on request; verdicts need backend verification | Anti-abuse, not a Play requirement; Google says it is one signal in an anti-abuse strategy, not a sole control | Medium-high (backend verification) | **Skip for MVP**; revisit if abuse (e.g. fake signups) appears. Source: https://developer.android.com/google/play/integrity/overview |
| OpenAPI Generator (Kotlin client from springdoc) | Apache-2.0 | Release 7.28.0 on 2026-11-26; pushed 2026-12-20; about 26.9k stars | Backend already exposes springdoc 3.0.3. Generated clients often need cleanup; the Kotlin generator's output quality for polymorphic DTOs here is **NOT VERIFIED** | Medium | **Conditional for A**: try it on one controller first; if output is messy, hand-write Retrofit interfaces for the ~10 endpoints actually used. Not needed for B |
| AppAuth-Android | Apache-2.0 | Pushed 2026-03-22 (about 9 months ago); latest release not returned by API (**NOT VERIFIED**); about 3.2k stars | Needed only for third-party OAuth/OIDC; the app uses first-party JWT | Medium | **Skip** (no OAuth in current auth design) |

## 3. Reuse conclusions

1. **Option B needs only Capacitor core/android/cli plus about five official plugins** (push-notifications, app, browser, filesystem, and optionally share/network). No JVM networking, DI, DB or serialization libraries are required, because the existing React code already covers those concerns.
2. **Option A's minimal justified set**: OkHttp (+ okhttp-sse), Retrofit, kotlinx.serialization, Navigation Compose, Material 3, DataStore, and FCM; add Room/WorkManager/Coil/Hilt-or-Koin only when a concrete requirement appears.
3. **Do not use `security-crypto`** in new code (deprecated).
4. **Defer** Credential Manager, Play Integrity, AppAuth, and OpenAPI-generated clients until a defined need exists.

## 4. Caveats on method

- GitHub star counts and push dates are point-in-time and measure popularity and activity, not security quality; **no vulnerability database (OSV/CVE) lookup was performed**, so security posture is NOT VERIFIED for every row.
- The "last listed" versions for AndroidX libraries come from Google Maven group index files; entries sorted lexicographically may include alphas, so I report the last stable line seen. Re-check in Android Studio's version catalog before use.
- Licences for npm packages were taken from npm metadata, GitHub repo licences from the API's SPDX field.
- Binary size, method count, and 16 KB native-library alignment of these dependencies were not measured; verify with APK Analyzer (https://developer.android.com/guide/practices/page-sizes).
