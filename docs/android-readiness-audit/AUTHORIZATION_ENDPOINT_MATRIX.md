# Authorization Endpoint Matrix

Produced by Agent B (Phase 1 security hardening) against the source on branch `worktree-agent-a050f198eda9cdfef`.

## How this was derived
A script walked every `*.java` under `backend/src/main/java/ai/careerpilot` containing `@RestController` (63 classes), took the class-level `@RequestMapping` as the base path, and recorded every `@Get/Post/Put/Patch/DeleteMapping` method (**301 endpoints**, file:line is the annotation line). Classification = the effective rule in `security/SecurityConfig.java` (URL-level, evidence: `PUBLIC_PATHS`, `AUTHENTICATED_DIAGNOSTICS`, `ADMIN_PATHS` and the `HttpMethod` rules in `filterChain`) plus the in-controller guards visible in source. Mappings declared with multi-line annotations or non-literal paths could be missed; treat the count as a lower bound (±few).

**Caveat on "User-owned":** that label means "authenticated, and the controller/service takes `AuthenticatedUser` and scopes by userId/orgId". Ownership checks were *individually verified* only for: jobs, applications, resumes/versions download (`ResumeVersionService.download`: resume owner + version owner), workflows (`WorkflowService.get/resume`: `userId.equals`), execution (`ExecutionController` passes `user.userId()` to every service call), job explain. The remaining ~170 were not each audited; they follow the repo convention but that is not proof.

## Roles
`JwtAuthFilter` grants `ROLE_<role claim>`. Rules use `hasRole('ADMIN')`. Registration currently stamps `OWNER` (`AuthService.java:67`, Agent D's area), so today **OWNER does not satisfy ADMIN rules**.

## Counts by class
| Class | Endpoints |
|---|---|
| Public | 2 listed controller routes (`/api/auth/register`, `/login`) + actuator `health`/`info` (not controllers) |
| Authenticated (any role) feature-detection | 1 |
| Authenticated, shared/global data | 15 |
| Authenticated, user/pool scoped | 9 |
| User-owned (userId/orgId scoped) | 179 |
| Admin — URL rule in SecurityConfig | 84 |
| Admin — in-controller guard (Agent A to convert) | 11 |
| Internal | none (no `@Controller` internal routes; agent-service is a separate process behind nginx) |

## Public allow-list after this change
`/api/auth/**`, `/actuator/health`, `/actuator/info`; Swagger/api-docs only when profile ≠ `prod` (ADMIN in prod). Removed from public: `/api/ai/health`, `/api/ai/stats`, `/api/diagnostics/**`, `/api/enterprise/**`, `/api/company-discovery/**`.

## Full table
Evidence paths are relative to `backend/src/main/java/ai/careerpilot/`.

| Method | Path | Class | Evidence (file:line) |
|---|---|---|---|
| POST | `/api/admin/candidate-profile/backfill` | Admin (in-controller guard, Agent A) | api/AdminCandidateProfileController.java:45 |
| POST | `/api/admin/job-intelligence/backfill` | Admin (in-controller guard, Agent A) | api/AdminJobIntelligenceController.java:35 |
| GET | `/api/admin/stats/provider-health` | Admin (in-controller guard, Agent A) | api/AdminStatsController.java:42 |
| GET | `/api/admin/stats/discovery` | Admin (in-controller guard, Agent A) | api/AdminStatsController.java:47 |
| GET | `/api/admin/stats/skill-heatmap` | Admin (in-controller guard, Agent A) | api/AdminStatsController.java:52 |
| GET | `/api/admin/stats/salary-intelligence` | Admin (in-controller guard, Agent A) | api/AdminStatsController.java:58 |
| GET | `/api/admin/stats/enrichment-metrics` | Admin (in-controller guard, Agent A) | api/AdminStatsController.java:63 |
| GET | `/api/admin/stats/duplicates` | Admin (in-controller guard, Agent A) | api/AdminStatsController.java:69 |
| GET | `/api/ai/health` | Admin (URL rule) | api/AiController.java:30 |
| GET | `/api/ai/stats` | Admin (URL rule) | api/AiController.java:35 |
| GET | `/api/ai/providers` | Admin (URL rule) | api/AiController.java:40 |
| GET | `/api/ai/providers/health` | Admin (URL rule) | api/AiController.java:45 |
| GET | `/api/ai/router/status` | Admin (URL rule) | api/AiController.java:50 |
| POST | `/api/applications` | User-owned (userId/orgId scoped) | api/ApplicationController.java:39 |
| GET | `/api/applications` | User-owned (userId/orgId scoped) | api/ApplicationController.java:45 |
| GET | `/api/applications/cards` | User-owned (userId/orgId scoped) | api/ApplicationController.java:54 |
| GET | `/api/applications/{id}` | User-owned (userId/orgId scoped) | api/ApplicationController.java:61 |
| GET | `/api/applications/{id}/guided-apply-brief` | User-owned (userId/orgId scoped) | api/ApplicationController.java:72 |
| GET | `/api/applications/{id}/execution-evidence` | User-owned (userId/orgId scoped) | api/ApplicationController.java:86 |
| PATCH | `/api/applications/{id}` | User-owned (userId/orgId scoped) | api/ApplicationController.java:93 |
| POST | `/api/applications/bulk` | User-owned (userId/orgId scoped) | api/ApplicationController.java:106 |
| POST | `/api/auth/register` | Public | api/AuthController.java:28 |
| POST | `/api/auth/login` | Public | api/AuthController.java:35 |
| GET | `/api/candidate-ats-profile` | User-owned (userId/orgId scoped) | api/CandidateAtsProfileController.java:46 |
| PUT | `/api/candidate-ats-profile` | User-owned (userId/orgId scoped) | api/CandidateAtsProfileController.java:64 |
| GET | `/api/candidate-ats-profile/completeness` | User-owned (userId/orgId scoped) | api/CandidateAtsProfileController.java:93 |
| GET | `/api/candidate/preferences` | User-owned (userId/orgId scoped) | api/CandidatePreferencesController.java:22 |
| PUT | `/api/candidate/preferences` | User-owned (userId/orgId scoped) | api/CandidatePreferencesController.java:27 |
| GET | `/api/candidate-profile` | User-owned (userId/orgId scoped) | api/CandidateProfileController.java:44 |
| POST | `/api/candidate-profile/preferences` | User-owned (userId/orgId scoped) | api/CandidateProfileController.java:57 |
| POST | `/api/candidate-profile/rebuild` | User-owned (userId/orgId scoped) | api/CandidateProfileController.java:68 |
| GET | `/api/candidate-profile/history` | User-owned (userId/orgId scoped) | api/CandidateProfileController.java:77 |
| GET | `/api/company-discovery/candidates` | Admin (URL rule) | api/CompanyDiscoveryController.java:28 |
| POST | `/api/company-discovery/{id}/approve` | Admin (URL rule) | api/CompanyDiscoveryController.java:33 |
| POST | `/api/company-discovery/{id}/reject` | Admin (URL rule) | api/CompanyDiscoveryController.java:39 |
| POST | `/api/company-discovery/run` | Admin (URL rule) | api/CompanyDiscoveryController.java:46 |
| GET | `/api/diagnostics/company-discovery` | Admin (URL rule) | api/CompanyDiscoveryDiagnosticsController.java:40 |
| POST | `/api/copilot/stream` | User-owned (userId/orgId scoped) | api/CopilotController.java:45 |
| GET | `/api/copilot/conversations` | User-owned (userId/orgId scoped) | api/CopilotController.java:89 |
| GET | `/api/copilot/conversations/{id}/messages` | User-owned (userId/orgId scoped) | api/CopilotController.java:94 |
| DELETE | `/api/copilot/conversations/{id}` | User-owned (userId/orgId scoped) | api/CopilotController.java:99 |
| GET | `/api/countries` | Authenticated (shared/global data) | api/CountryController.java:45 |
| GET | `/api/countries/{code}` | Authenticated (shared/global data) | api/CountryController.java:52 |
| GET | `/api/countries/{code}/career-fit` | Authenticated (shared/global data) | api/CountryController.java:64 |
| GET | `/api/dashboard` | User-owned (userId/orgId scoped) | api/DashboardController.java:19 |
| GET | `/api/diagnostics/ai` | Admin (URL rule) | api/DiagnosticsController.java:107 |
| GET | `/api/diagnostics/candidate-profile` | Admin (URL rule) | api/DiagnosticsController.java:155 |
| GET | `/api/diagnostics/job-enrichment` | Admin (URL rule) | api/DiagnosticsController.java:165 |
| GET | `/api/diagnostics/match-cache` | Admin (URL rule) | api/DiagnosticsController.java:175 |
| GET | `/api/diagnostics/resume-tailoring` | Admin (URL rule) | api/DiagnosticsController.java:185 |
| GET | `/api/diagnostics/resume-tailoring/queue` | Admin (URL rule) | api/DiagnosticsController.java:195 |
| GET | `/api/diagnostics/resume-tailoring/health` | Admin (URL rule) | api/DiagnosticsController.java:221 |
| GET | `/api/diagnostics/ats-optimization` | Admin (URL rule) | api/DiagnosticsController.java:260 |
| GET | `/api/diagnostics/ats-optimization/queue` | Admin (URL rule) | api/DiagnosticsController.java:270 |
| GET | `/api/diagnostics/ats-optimization/health` | Admin (URL rule) | api/DiagnosticsController.java:295 |
| GET | `/api/diagnostics/workflow` | Admin (URL rule) | api/DiagnosticsController.java:333 |
| GET | `/api/employer-questions` | User-owned (userId/orgId scoped) | api/EmployerQuestionController.java:42 |
| POST | `/api/employer-questions/observe` | User-owned (userId/orgId scoped) | api/EmployerQuestionController.java:57 |
| POST | `/api/employer-questions/resolve` | User-owned (userId/orgId scoped) | api/EmployerQuestionController.java:79 |
| POST | `/api/employer-questions/answers/draft` | User-owned (userId/orgId scoped) | api/EmployerQuestionController.java:93 |
| POST | `/api/employer-questions/answers/{answerId}/approve` | User-owned (userId/orgId scoped) | api/EmployerQuestionController.java:110 |
| GET | `/api/employer-questions/answers/pending` | User-owned (userId/orgId scoped) | api/EmployerQuestionController.java:123 |
| GET | `/api/enterprise/connectors` | Admin (URL rule) | api/EnterpriseConnectorController.java:29 |
| GET | `/api/enterprise/connectors/{id}` | Admin (URL rule) | api/EnterpriseConnectorController.java:34 |
| POST | `/api/enterprise/connectors/{id}/enable` | Admin (URL rule) | api/EnterpriseConnectorController.java:40 |
| POST | `/api/enterprise/connectors/{id}/disable` | Admin (URL rule) | api/EnterpriseConnectorController.java:46 |
| POST | `/api/enterprise/connectors/{id}/sync` | Admin (URL rule) | api/EnterpriseConnectorController.java:52 |
| POST | `/api/enterprise/connectors/sync-all` | Admin (URL rule) | api/EnterpriseConnectorController.java:57 |
| POST | `/api/enterprise/connectors/sync-failed` | Admin (URL rule) | api/EnterpriseConnectorController.java:62 |
| GET | `/api/enterprise/connectors/statistics` | Admin (URL rule) | api/EnterpriseConnectorController.java:67 |
| GET | `/api/enterprise/connectors/health` | Admin (URL rule) | api/EnterpriseConnectorController.java:72 |
| GET | `/api/jobs/international/countries` | Authenticated (shared/global data) | api/InternationalJobController.java:54 |
| GET | `/api/jobs/international/intelligence/{countryCode}` | Authenticated (shared/global data) | api/InternationalJobController.java:59 |
| GET | `/api/jobs/international/ranked` | Authenticated (shared/global data) | api/InternationalJobController.java:65 |
| GET | `/api/jobs/international/dashboard` | Authenticated (shared/global data) | api/InternationalJobController.java:94 |
| GET | `/api/jobs` | User-owned (userId/orgId scoped) | api/JobController.java:66 |
| POST | `/api/jobs` | User-owned (userId/orgId scoped) | api/JobController.java:75 |
| GET | `/api/jobs/{id}` | Authenticated (user-scoped / pool) | api/JobController.java:80 |
| GET | `/api/jobs/by-ids` | User-owned (userId/orgId scoped) | api/JobController.java:91 |
| GET | `/api/jobs/recommended` | Authenticated (user-scoped / pool) | api/JobController.java:106 |
| GET | `/api/jobs/discovered` | Authenticated (shared/global data) | api/JobController.java:123 |
| GET | `/api/jobs/search/semantic` | Authenticated (user-scoped / pool) | api/JobController.java:141 |
| POST | `/api/jobs/embeddings/backfill` | Admin (URL rule) | api/JobController.java:152 |
| POST | `/api/jobs/enrich/backfill` | Admin (URL rule) | api/JobController.java:164 |
| POST | `/api/jobs/{id}/enrich` | Admin (URL rule) | api/JobController.java:175 |
| GET | `/api/jobs/{id}/enrichment` | Authenticated (user-scoped / pool) | api/JobController.java:188 |
| POST | `/api/jobs/dedup/backfill` | Admin (URL rule) | api/JobController.java:201 |
| GET | `/api/jobs/pool` | Authenticated (shared/global data) | api/JobController.java:212 |
| POST | `/api/jobs/{id}/explain` | Authenticated (user-scoped / pool) | api/JobController.java:223 |
| POST | `/api/jobs/telemetry` | Authenticated (user-scoped / pool) | api/JobController.java:232 |
| POST | `/api/jobs/discovery/run` | Authenticated (shared/global data) | api/JobController.java:242 |
| GET | `/api/jobs/discovery/audit` | Admin (URL rule) | api/JobController.java:248 |
| POST | `/api/jobs/discovery/backfill/{provider}` | Admin (URL rule) | api/JobController.java:259 |
| POST | `/api/jobs/discovery/backfill` | Admin (URL rule) | api/JobController.java:275 |
| GET | `/api/jobs/recommendations/audit` | Authenticated (user-scoped / pool) | api/JobController.java:300 |
| POST | `/api/jobs/recommendations/rebuild` | Authenticated (user-scoped / pool) | api/JobController.java:310 |
| GET | `/api/jobs/discovery/lake/status` | Authenticated (shared/global data) | api/JobDiscoveryController.java:66 |
| GET | `/api/jobs/discovery/lake/providers` | Authenticated (shared/global data) | api/JobDiscoveryController.java:82 |
| GET | `/api/jobs/discovery/lake/audit` | Authenticated (shared/global data) | api/JobDiscoveryController.java:95 |
| POST | `/api/jobs/discovery/lake/run` | Admin (in-controller guard, Agent A) | api/JobDiscoveryController.java:109 |
| GET | `/api/diagnostics/job-providers/enterprise` | Admin (URL rule) | api/JobDiscoveryDiagnosticsController.java:80 |
| GET | `/api/diagnostics/job-providers/providers` | Admin (URL rule) | api/JobDiscoveryDiagnosticsController.java:167 |
| GET | `/api/diagnostics/job-providers/providers/{provider}` | Admin (URL rule) | api/JobDiscoveryDiagnosticsController.java:177 |
| GET | `/api/diagnostics/job-providers/discovery` | Admin (URL rule) | api/JobDiscoveryDiagnosticsController.java:188 |
| POST | `/api/missions` | User-owned (userId/orgId scoped) | api/MissionController.java:29 |
| GET | `/api/missions` | User-owned (userId/orgId scoped) | api/MissionController.java:35 |
| GET | `/api/missions/{id}` | User-owned (userId/orgId scoped) | api/MissionController.java:40 |
| PUT | `/api/missions/{id}` | User-owned (userId/orgId scoped) | api/MissionController.java:45 |
| DELETE | `/api/missions/{id}` | User-owned (userId/orgId scoped) | api/MissionController.java:51 |
| POST | `/api/orchestrator/run/{missionId}` | User-owned (userId/orgId scoped) | api/MissionOrchestratorController.java:25 |
| GET | `/api/orchestrator/status/{missionId}` | User-owned (userId/orgId scoped) | api/MissionOrchestratorController.java:30 |
| GET | `/api/diagnostics/observability` | Admin (URL rule) | api/ObservabilityController.java:50 |
| GET | `/api/diagnostics/gap-analysis` | Admin (URL rule) | api/PipelineDiagnosticsController.java:74 |
| GET | `/api/diagnostics/ats-explainability` | Admin (URL rule) | api/PipelineDiagnosticsController.java:81 |
| GET | `/api/diagnostics/cover-letter` | Admin (URL rule) | api/PipelineDiagnosticsController.java:88 |
| GET | `/api/diagnostics/application-package` | Admin (URL rule) | api/PipelineDiagnosticsController.java:95 |
| GET | `/api/diagnostics/auto-apply-package` | Admin (URL rule) | api/PipelineDiagnosticsController.java:102 |
| GET | `/api/recommendations` | User-owned (userId/orgId scoped) | api/RecommendationController.java:61 |
| GET | `/api/recommendations/must-apply` | User-owned (userId/orgId scoped) | api/RecommendationController.java:70 |
| GET | `/api/recommendations/human-review` | User-owned (userId/orgId scoped) | api/RecommendationController.java:78 |
| GET | `/api/recommendations/audit` | User-owned (userId/orgId scoped) | api/RecommendationController.java:86 |
| POST | `/api/recommendations/approve` | User-owned (userId/orgId scoped) | api/RecommendationController.java:91 |
| POST | `/api/recommendations/reject` | User-owned (userId/orgId scoped) | api/RecommendationController.java:96 |
| POST | `/api/recommendations/save` | User-owned (userId/orgId scoped) | api/RecommendationController.java:101 |
| POST | `/api/recommendations/archive` | User-owned (userId/orgId scoped) | api/RecommendationController.java:106 |
| POST | `/api/recommendations/feedback` | User-owned (userId/orgId scoped) | api/RecommendationController.java:141 |
| GET | `/api/recommendations/feedback` | User-owned (userId/orgId scoped) | api/RecommendationController.java:169 |
| GET | `/api/recommendations/behavior-profile` | User-owned (userId/orgId scoped) | api/RecommendationController.java:178 |
| POST | `/api/recommendations/behavior-profile/rebuild` | User-owned (userId/orgId scoped) | api/RecommendationController.java:188 |
| POST | `/api/resumesmultipart/form-data` | User-owned (userId/orgId scoped) | api/ResumeController.java:39 |
| GET | `/api/resumes` | User-owned (userId/orgId scoped) | api/ResumeController.java:45 |
| GET | `/api/resumes/{id}/versions` | User-owned (userId/orgId scoped) | api/ResumeController.java:51 |
| GET | `/api/resumes/{id}/versions/{versionId}/download` | User-owned (userId/orgId scoped) | api/ResumeController.java:59 |
| GET | `/api/resumes/intelligence/dashboard` | User-owned (userId/orgId scoped) | api/ResumeController.java:75 |
| POST | `/api/resumes/{id}/analyze` | User-owned (userId/orgId scoped) | api/ResumeController.java:82 |
| POST | `/api/resumes/{id}/reanalyze` | User-owned (userId/orgId scoped) | api/ResumeController.java:89 |
| GET | `/api/resumes/{id}/status` | User-owned (userId/orgId scoped) | api/ResumeController.java:95 |
| GET | `/api/resumes/{id}/analysis` | User-owned (userId/orgId scoped) | api/ResumeController.java:102 |
| GET | `/api/resumes/{id}/history` | User-owned (userId/orgId scoped) | api/ResumeController.java:110 |
| GET | `/api/admin/retention/status` | Admin (in-controller guard, Agent A) | api/RetentionController.java:38 |
| POST | `/api/admin/retention/run` | Admin (in-controller guard, Agent A) | api/RetentionController.java:47 |
| POST | `/api/skill-gap/{missionId}/run` | User-owned (userId/orgId scoped) | api/SkillGapController.java:29 |
| GET | `/api/skill-gap/{missionId}/latest` | User-owned (userId/orgId scoped) | api/SkillGapController.java:34 |
| GET | `/api/skill-gap/{missionId}/history` | User-owned (userId/orgId scoped) | api/SkillGapController.java:39 |
| POST | `/api/strategy/generate` | User-owned (userId/orgId scoped) | api/StrategyController.java:28 |
| GET | `/api/strategy/{missionId}` | User-owned (userId/orgId scoped) | api/StrategyController.java:33 |
| PUT | `/api/strategy/action/{id}/complete` | User-owned (userId/orgId scoped) | api/StrategyController.java:38 |
| POST | `/api/workflows/run` | User-owned (userId/orgId scoped) | api/WorkflowController.java:20 |
| POST | `/api/workflows/{threadId}/resume` | User-owned (userId/orgId scoped) | api/WorkflowController.java:25 |
| GET | `/api/workflows/{threadId}` | User-owned (userId/orgId scoped) | api/WorkflowController.java:34 |
| GET | `/api/workflows` | User-owned (userId/orgId scoped) | api/WorkflowController.java:39 |
| GET | `/api/workflow-definitions` | Authenticated (shared/global data) | api/WorkflowRegistryController.java:41 |
| POST | `/api/workflow/register` | Admin (URL rule) | api/WorkflowRegistryController.java:46 |
| POST | `/api/workflow/{id}/execute` | Authenticated (shared/global data) | api/WorkflowRegistryController.java:51 |
| GET | `/api/autopilot/decisions/{jobId}` | User-owned (userId/orgId scoped) | autopilot/api/AutopilotController.java:46 |
| GET | `/api/autopilot/submissions/{jobId}` | User-owned (userId/orgId scoped) | autopilot/api/AutopilotController.java:53 |
| GET | `/api/autopilot/interview-prep/{jobId}` | User-owned (userId/orgId scoped) | autopilot/api/AutopilotController.java:60 |
| GET | `/api/autopilot/company-research/{jobId}` | User-owned (userId/orgId scoped) | autopilot/api/AutopilotController.java:67 |
| POST | `/api/autopilot/run` | User-owned (userId/orgId scoped) | autopilot/api/AutopilotController.java:74 |
| GET | `/api/diagnostics/autopilot` | Admin (URL rule) | autopilot/api/AutopilotDiagnosticsController.java:55 |
| GET | `/api/diagnostics/autopilot/decision` | Admin (URL rule) | autopilot/api/AutopilotDiagnosticsController.java:70 |
| GET | `/api/diagnostics/autopilot/apply` | Admin (URL rule) | autopilot/api/AutopilotDiagnosticsController.java:80 |
| POST | `/api/autopilot/email/inbound` | User-owned (userId/orgId scoped) | autopilot/email/AutopilotEmailController.java:31 |
| GET | `/api/career-timeline` | User-owned (userId/orgId scoped) | careertimeline/api/CareerTimelineController.java:32 |
| GET | `/api/diagnostics/company` | Admin (URL rule) | companyintel/api/CompanyIntelDiagnosticsController.java:63 |
| GET | `/api/company/search` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:77 |
| GET | `/api/company/{id}` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:85 |
| GET | `/api/company/{id}/timeline` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:91 |
| GET | `/api/company/{id}/knowledge` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:99 |
| GET | `/api/company/{id}/history` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:106 |
| GET | `/api/company/{id}/history/compare` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:114 |
| POST | `/api/company/{id}/history/rollback` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:122 |
| GET | `/api/company/{id}/similar` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:129 |
| GET | `/api/company/{id}/technology` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:137 |
| GET | `/api/company/{id}/skills` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:142 |
| GET | `/api/company/{id}/culture` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:147 |
| GET | `/api/company/{id}/interviews` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:160 |
| GET | `/api/company/compare` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:174 |
| GET | `/api/company/graph` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:191 |
| GET | `/api/company/statistics` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:202 |
| GET | `/api/company/fit` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:227 |
| GET | `/api/company/{id}/interview-intelligence` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:240 |
| GET | `/api/company/{id}/hiring-intelligence` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:255 |
| GET | `/api/company/{id}/technology-taxonomy` | User-owned (userId/orgId scoped) | companyintel/api/CompanyIntelligenceController.java:274 |
| GET | `/api/daily-discovery/summary` | User-owned (userId/orgId scoped) | dailydiscovery/api/DailyDiscoveryController.java:41 |
| GET | `/api/daily-discovery/analytics` | User-owned (userId/orgId scoped) | dailydiscovery/api/DailyDiscoveryController.java:48 |
| POST | `/api/daily-discovery/run` | Admin (URL rule) | dailydiscovery/api/DailyDiscoveryController.java:53 |
| GET | `/api/diagnostics/daily-discovery` | Admin (URL rule) | dailydiscovery/api/DailyDiscoveryDiagnosticsController.java:55 |
| GET | `/api/diagnostics/daily-discovery/providers` | Admin (URL rule) | dailydiscovery/api/DailyDiscoveryDiagnosticsController.java:67 |
| GET | `/api/jobs/{id}/relevance` | Authenticated (user-scoped / pool) | discovery/relevance/api/JobRelevanceController.java:39 |
| POST | `/api/execution/validate-page` | Admin (URL rule) | execution/api/ExecutionController.java:72 |
| GET | `/api/execution/pending` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:110 |
| POST | `/api/execution/approve/{id}` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:116 |
| POST | `/api/execution/reject/{id}` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:124 |
| GET | `/api/execution/executions/{id}` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:132 |
| POST | `/api/execution/executions/{id}/cancel` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:143 |
| POST | `/api/execution/executions/{id}/retry-now` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:157 |
| GET | `/api/execution/executions/{id}/detail` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:170 |
| GET | `/api/execution/executions/{id}/timeline` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:189 |
| GET | `/api/execution/executions/{id}/explain` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:196 |
| GET | `/api/execution/executions/{id}/evidence` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:204 |
| GET | `/api/execution/executions/{id}/timeline-export` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:220 |
| POST | `/api/execution/executions/{id}/manual-review` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:237 |
| GET | `/api/execution/tracking` | User-owned (userId/orgId scoped) | execution/api/ExecutionController.java:252 |
| GET | `/api/diagnostics/application-execution` | Admin (URL rule) | execution/api/ExecutionDiagnosticsController.java:113 |
| GET | `/api/diagnostics/browser` | Admin (URL rule) | execution/api/ExecutionDiagnosticsController.java:137 |
| GET | `/api/diagnostics/ats` | Admin (URL rule) | execution/api/ExecutionDiagnosticsController.java:159 |
| GET | `/api/diagnostics/tracking` | Admin (URL rule) | execution/api/ExecutionDiagnosticsController.java:173 |
| GET | `/api/diagnostics/analytics` | Admin (URL rule) | execution/api/ExecutionDiagnosticsController.java:180 |
| GET | `/api/diagnostics/submission-verification` | Admin (URL rule) | execution/api/ExecutionDiagnosticsController.java:192 |
| GET | `/api/diagnostics/automation-recovery` | Admin (URL rule) | execution/api/ExecutionDiagnosticsController.java:217 |
| GET | `/api/diagnostics/operations/summary` | Admin (URL rule) | execution/api/ExecutionDiagnosticsController.java:241 |
| GET | `/api/diagnostics/operations/stages` | Admin (URL rule) | execution/api/ExecutionDiagnosticsController.java:254 |
| GET | `/api/diagnostics/operations/fleet` | Admin (URL rule) | execution/api/ExecutionDiagnosticsController.java:262 |
| GET | `/api/diagnostics/operations/queues` | Admin (URL rule) | execution/api/ExecutionDiagnosticsController.java:270 |
| GET | `/api/intelligence/optimization` | User-owned (userId/orgId scoped) | intelligence/api/ProductionIntelligenceController.java:51 |
| GET | `/api/diagnostics/learning` | Admin (URL rule) | learning/api/LearningDiagnosticsController.java:61 |
| GET | `/api/diagnostics/learning/success` | Admin (URL rule) | learning/api/LearningDiagnosticsController.java:73 |
| GET | `/api/diagnostics/learning/failure` | Admin (URL rule) | learning/api/LearningDiagnosticsController.java:80 |
| GET | `/api/diagnostics/learning/resume` | Admin (URL rule) | learning/api/LearningDiagnosticsController.java:87 |
| GET | `/api/diagnostics/learning/career` | Admin (URL rule) | learning/api/LearningDiagnosticsController.java:94 |
| GET | `/api/career-memory/timeline` | User-owned (userId/orgId scoped) | memory/api/CareerMemoryController.java:42 |
| GET | `/api/career-memory` | User-owned (userId/orgId scoped) | memory/api/CareerMemoryController.java:53 |
| GET | `/api/career-memory/summary` | User-owned (userId/orgId scoped) | memory/api/CareerMemoryController.java:61 |
| POST | `/api/career-memory` | User-owned (userId/orgId scoped) | memory/api/CareerMemoryController.java:74 |
| POST | `/api/career-memory/{id}/confirm` | User-owned (userId/orgId scoped) | memory/api/CareerMemoryController.java:86 |
| POST | `/api/career-memory/{id}/forget` | User-owned (userId/orgId scoped) | memory/api/CareerMemoryController.java:97 |
| GET | `/api/diagnostics/career-memory` | Admin (URL rule) | memory/api/CareerMemoryDiagnosticsController.java:50 |
| GET | `/api/offers` | User-owned (userId/orgId scoped) | offer/api/OfferController.java:45 |
| GET | `/api/offers/{id}` | User-owned (userId/orgId scoped) | offer/api/OfferController.java:51 |
| POST | `/api/offers` | User-owned (userId/orgId scoped) | offer/api/OfferController.java:60 |
| GET | `/api/offers/compare` | User-owned (userId/orgId scoped) | offer/api/OfferController.java:82 |
| GET | `/api/application-package/{id}` | User-owned (userId/orgId scoped) | packageintel/api/ApplicationPackageController.java:39 |
| GET | `/api/application-package/{id}/history` | User-owned (userId/orgId scoped) | packageintel/api/ApplicationPackageController.java:46 |
| GET | `/api/application-package/{id}/compare/{version}` | User-owned (userId/orgId scoped) | packageintel/api/ApplicationPackageController.java:53 |
| GET | `/api/application-package/{id}/validation` | User-owned (userId/orgId scoped) | packageintel/api/ApplicationPackageController.java:65 |
| POST | `/api/application-package/{jobId}/generate` | User-owned (userId/orgId scoped) | packageintel/api/ApplicationPackageController.java:76 |
| GET | `/api/diagnostics/package-intelligence` | Admin (URL rule) | packageintel/api/ApplicationPackageDiagnosticsController.java:55 |
| POST | `/api/resume/tailor` | User-owned (userId/orgId scoped) | resumetailoring/api/ResumeTailoringController.java:45 |
| GET | `/api/resume/tailor/jobs/{jobId}` | User-owned (userId/orgId scoped) | resumetailoring/api/ResumeTailoringController.java:56 |
| GET | `/api/resume/tailored` | User-owned (userId/orgId scoped) | resumetailoring/api/ResumeTailoringController.java:65 |
| GET | `/api/resume/tailored/history` | User-owned (userId/orgId scoped) | resumetailoring/api/ResumeTailoringController.java:74 |
| POST | `/api/resume/tailored/rebuild` | User-owned (userId/orgId scoped) | resumetailoring/api/ResumeTailoringController.java:80 |
| POST | `/api/resume/ats/analyze` | User-owned (userId/orgId scoped) | resumetailoring/ats/AtsOptimizationController.java:37 |
| GET | `/api/resume/ats/jobs/{jobId}` | User-owned (userId/orgId scoped) | resumetailoring/ats/AtsOptimizationController.java:48 |
| GET | `/api/resume/ats/latest` | User-owned (userId/orgId scoped) | resumetailoring/ats/AtsOptimizationController.java:57 |
| GET | `/api/resume/ats/history` | User-owned (userId/orgId scoped) | resumetailoring/ats/AtsOptimizationController.java:66 |
| GET | `/api/application-review/{packageId}` | User-owned (userId/orgId scoped) | review/api/ApplicationReviewController.java:35 |
| GET | `/api/application-review/{packageId}/history` | User-owned (userId/orgId scoped) | review/api/ApplicationReviewController.java:43 |
| GET | `/api/application-review/{packageId}/quality` | User-owned (userId/orgId scoped) | review/api/ApplicationReviewController.java:50 |
| POST | `/api/application-review/{packageId}/run` | User-owned (userId/orgId scoped) | review/api/ApplicationReviewController.java:58 |
| GET | `/api/diagnostics/application-review` | Admin (URL rule) | review/api/ApplicationReviewDiagnosticsController.java:51 |
| GET | `/api/story` | User-owned (userId/orgId scoped) | story/api/StoryController.java:51 |
| GET | `/api/story/{id}` | User-owned (userId/orgId scoped) | story/api/StoryController.java:57 |
| GET | `/api/story/categories` | User-owned (userId/orgId scoped) | story/api/StoryController.java:63 |
| GET | `/api/story/analytics` | User-owned (userId/orgId scoped) | story/api/StoryController.java:69 |
| GET | `/api/story/{id}/history` | User-owned (userId/orgId scoped) | story/api/StoryController.java:75 |
| GET | `/api/story/similar/{id}` | User-owned (userId/orgId scoped) | story/api/StoryController.java:82 |
| GET | `/api/story/search` | User-owned (userId/orgId scoped) | story/api/StoryController.java:89 |
| POST | `/api/story/extract` | User-owned (userId/orgId scoped) | story/api/StoryController.java:96 |
| POST | `/api/story/generate` | User-owned (userId/orgId scoped) | story/api/StoryController.java:103 |
| POST | `/api/story/create` | User-owned (userId/orgId scoped) | story/api/StoryController.java:111 |
| POST | `/api/story/{id}/improve` | User-owned (userId/orgId scoped) | story/api/StoryController.java:130 |
| POST | `/api/story/{id}/rate` | User-owned (userId/orgId scoped) | story/api/StoryController.java:140 |
| POST | `/api/story/use` | User-owned (userId/orgId scoped) | story/api/StoryController.java:148 |
| POST | `/api/story/recommend` | User-owned (userId/orgId scoped) | story/api/StoryController.java:157 |
| GET | `/api/diagnostics/story` | Admin (URL rule) | story/api/StoryDiagnosticsController.java:60 |
| POST | `/api/application-submission` | User-owned (userId/orgId scoped) | submission/api/ApplicationSubmissionController.java:30 |
| GET | `/api/application-submission` | User-owned (userId/orgId scoped) | submission/api/ApplicationSubmissionController.java:38 |
| GET | `/api/application-submission/{id}` | User-owned (userId/orgId scoped) | submission/api/ApplicationSubmissionController.java:43 |
| GET | `/api/application-submission/{id}/status` | User-owned (userId/orgId scoped) | submission/api/ApplicationSubmissionController.java:50 |
| GET | `/api/application-submission/{id}/history` | User-owned (userId/orgId scoped) | submission/api/ApplicationSubmissionController.java:58 |
| GET | `/api/application-submission/queue` | User-owned (userId/orgId scoped) | submission/api/ApplicationSubmissionController.java:66 |
| POST | `/api/application-submission/{id}/report-submitted` | User-owned (userId/orgId scoped) | submission/api/ApplicationSubmissionController.java:79 |
| GET | `/api/diagnostics/application-submission` | Authenticated (any role) | submission/api/ApplicationSubmissionDiagnosticsController.java:38 |
| GET | `/api/workflow/applications/{jobId}/lifecycle` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:83 |
| GET | `/api/workflow/applications/{jobId}/timeline` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:91 |
| GET | `/api/workflow/interviews` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:97 |
| GET | `/api/workflow/analytics` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:103 |
| GET | `/api/workflow/career-intelligence` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:109 |
| GET | `/api/workflow/career-learning` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:120 |
| POST | `/api/workflow/career-goal/recompute` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:144 |
| GET | `/api/workflow/career-goal/supported-goals` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:150 |
| POST | `/api/workflow/career-goal/plan` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:156 |
| GET | `/api/workflow/executive/decisions` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:167 |
| POST | `/api/workflow/applications/{jobId}/status` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:176 |
| POST | `/api/workflow/applications/{jobId}/seed` | User-owned (userId/orgId scoped) | workflow/api/WorkflowController.java:191 |
| GET | `/api/diagnostics/application-tracking` | Admin (URL rule) | workflow/api/WorkflowDiagnosticsController.java:94 |
| GET | `/api/diagnostics/application-timeline` | Admin (URL rule) | workflow/api/WorkflowDiagnosticsController.java:101 |
| GET | `/api/diagnostics/email-intelligence` | Admin (URL rule) | workflow/api/WorkflowDiagnosticsController.java:108 |
| GET | `/api/diagnostics/interview-tracking` | Admin (URL rule) | workflow/api/WorkflowDiagnosticsController.java:115 |
| GET | `/api/diagnostics/application-analytics` | Admin (URL rule) | workflow/api/WorkflowDiagnosticsController.java:122 |
| GET | `/api/diagnostics/career-intelligence` | Admin (URL rule) | workflow/api/WorkflowDiagnosticsController.java:129 |
| GET | `/api/diagnostics/workflow-correlation` | Admin (URL rule) | workflow/api/WorkflowDiagnosticsController.java:141 |
| GET | `/api/diagnostics/workflow-dead-letter` | Admin (URL rule) | workflow/api/WorkflowDiagnosticsController.java:159 |
| GET | `/api/workflow/correlation/{correlationId}` | User-owned (userId/orgId scoped) | workflow/api/WorkflowTraceController.java:38 |
| GET | `/api/workflow/correlation/{correlationId}/summary` | User-owned (userId/orgId scoped) | workflow/api/WorkflowTraceController.java:44 |
| GET | `/api/workflow/diagnostics/correlation/{correlationId}` | User-owned (userId/orgId scoped) | workflow/api/WorkflowTraceController.java:50 |
| GET | `/api/workflow/correlation/{correlationId}/graph` | User-owned (userId/orgId scoped) | workflow/api/WorkflowTraceController.java:56 |
| GET | `/api/workflow/correlation/{correlationId}/events` | User-owned (userId/orgId scoped) | workflow/api/WorkflowTraceController.java:62 |
| GET | `/api/interviews` | User-owned (userId/orgId scoped) | workflow/interview/api/InterviewController.java:48 |