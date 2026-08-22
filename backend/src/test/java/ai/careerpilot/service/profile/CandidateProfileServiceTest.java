package ai.careerpilot.service.profile;

import ai.careerpilot.api.dto.CandidatePreferencesDto;
import ai.careerpilot.api.dto.CandidateProfileDto;
import ai.careerpilot.domain.CandidateProfile;
import ai.careerpilot.domain.CandidateProfileVersion;
import ai.careerpilot.domain.Resume;
import ai.careerpilot.jobdiscovery.TechnologyTaxonomy.TechnologyDomain;
import ai.careerpilot.repo.CandidateProfileRepository;
import ai.careerpilot.repo.CandidateProfileVersionRepository;
import ai.careerpilot.repo.ResumeRepository;
import ai.careerpilot.service.CandidatePreferencesService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Behavioral guards for the profile orchestrator — the two decisions that define Phase 1:
 * resume changes run the LLM; preference-only changes re-merge WITHOUT the LLM. Plus version
 * auditing and failure isolation. Pure Mockito — no Spring context.
 */
class CandidateProfileServiceTest {

    private CandidateProfileRepository profiles;
    private CandidateProfileVersionRepository versions;
    private ResumeRepository resumes;
    private CandidatePreferencesService preferences;
    private CandidateProfileExtractor extractor;
    private CandidateProfileMetrics metrics;
    private CandidateProfileService service;

    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        profiles = mock(CandidateProfileRepository.class);
        versions = mock(CandidateProfileVersionRepository.class);
        resumes = mock(ResumeRepository.class);
        preferences = mock(CandidatePreferencesService.class);
        extractor = mock(CandidateProfileExtractor.class);
        metrics = new CandidateProfileMetrics();
        // Default: Phase 2 flag OFF, matching every pre-Phase-2 test's expectation of unchanged behavior.
        service = service(false);

        when(preferences.get(any())).thenReturn(CandidatePreferencesDto.defaults());
        when(profiles.save(any())).thenAnswer(inv -> {
            CandidateProfile p = inv.getArgument(0);
            if (p.getId() == null) p.setId(UUID.randomUUID());
            return p;
        });
        when(versions.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private CandidateProfileService service(boolean aiExpertiseEnabled) {
        return new CandidateProfileService(profiles, versions, resumes, preferences, extractor, metrics,
                new AiExpertiseClassifier(), aiExpertiseEnabled);
    }

    private ResumeIntelligence intelligence() {
        return intelligence(List.of());
    }

    private ResumeIntelligence intelligence(List<AiEvidenceEntry> aiEvidence) {
        return new ResumeIntelligence(12, "Senior Java Developer", "Architect",
                List.of("Java", "Spring Boot"), List.of("Solution Architect"),
                List.of("Finance"), List.of("English"), "Summary.", BigDecimal.valueOf(0.9),
                List.of("Kubernetes", "AWS"), List.of("AWS Certified Solutions Architect"),
                List.of("Financial Services"), true, true, List.of("Engineering Manager"), aiEvidence);
    }

    private Resume resume(UUID id) {
        return Resume.builder().id(id).userId(userId).parsedText("resume text").build();
    }

    @Test
    void resumeChangedRunsLlmAndPersistsProfileAndVersion() {
        UUID resumeId = UUID.randomUUID();
        when(resumes.findById(resumeId)).thenReturn(Optional.of(resume(resumeId)));
        when(profiles.findByUserId(userId)).thenReturn(Optional.empty());
        when(extractor.extract(anyString())).thenReturn(intelligence());

        Optional<CandidateProfileDto> result =
                service.onResumeChanged(userId, resumeId, "RESUME_UPLOADED");

        assertTrue(result.isPresent());
        assertEquals("Senior Java Developer", result.get().currentRole());
        assertEquals(List.of("Kubernetes", "AWS"), result.get().technologies());
        assertEquals(List.of("AWS Certified Solutions Architect"), result.get().certifications());
        assertEquals(List.of("Financial Services"), result.get().industries());
        assertEquals(Boolean.TRUE, result.get().leadershipExperience());
        assertEquals(Boolean.TRUE, result.get().cloudExpertise());
        assertEquals(List.of("Engineering Manager"), result.get().careerGoals());
        verify(extractor, times(1)).extract(anyString());
        verify(profiles, times(1)).save(any());

        org.mockito.ArgumentCaptor<CandidateProfileVersion> ver =
                org.mockito.ArgumentCaptor.forClass(CandidateProfileVersion.class);
        verify(versions).save(ver.capture());
        assertEquals("RESUME_UPLOADED", ver.getValue().getReason());
        assertNull(ver.getValue().getBeforeJson(), "first generation has no 'before'");
        assertEquals(1L, metrics.snapshot().get("profileGenerationSuccess"));
    }

    @Test
    void preferencesChangedDoesNotRunLlmAndReMergesFromCache() {
        CandidateProfile existing = CandidateProfile.builder()
                .id(UUID.randomUUID()).userId(userId)
                .currentRole("Senior Java Developer").seniorityLevel("Architect")
                .skillsJson("[\"Java\",\"Spring Boot\"]")
                .resumeFingerprint("abc")
                .build();
        when(profiles.findByUserId(userId)).thenReturn(Optional.of(existing));

        Optional<CandidateProfileDto> result = service.onPreferencesChanged(userId);

        assertTrue(result.isPresent());
        assertEquals("Senior Java Developer", result.get().currentRole(), "cached AI fields preserved");
        verify(extractor, never()).extract(anyString());     // ← the key guarantee: no LLM call
        verify(profiles, times(1)).save(any());

        org.mockito.ArgumentCaptor<CandidateProfileVersion> ver =
                org.mockito.ArgumentCaptor.forClass(CandidateProfileVersion.class);
        verify(versions).save(ver.capture());
        assertEquals("PREFERENCES_UPDATED", ver.getValue().getReason());
        assertEquals(1L, metrics.snapshot().get("preferenceUpdates"));
        assertEquals(0L, metrics.snapshot().get("profileGenerationCount"), "no generation attempted");
    }

    @Test
    void preferencesChangedWithNoProfileCreatesPreferencesOnlyProfileWithoutLlm() {
        when(profiles.findByUserId(userId)).thenReturn(Optional.empty());

        Optional<CandidateProfileDto> result = service.onPreferencesChanged(userId);

        assertTrue(result.isPresent());
        assertNull(result.get().currentRole());
        verify(extractor, never()).extract(anyString());
        verify(profiles, times(1)).save(any());
    }

    @Test
    void rebuildForcesLlmAndCountsRebuildRequest() {
        UUID resumeId = UUID.randomUUID();
        when(resumes.findByUserIdOrderByCreatedAtDesc(userId)).thenReturn(List.of(resume(resumeId)));
        when(profiles.findByUserId(userId)).thenReturn(Optional.empty());
        when(extractor.extract(anyString())).thenReturn(intelligence());

        Optional<CandidateProfileDto> result = service.rebuild(userId);

        assertTrue(result.isPresent());
        verify(extractor, times(1)).extract(anyString());
        assertEquals(1L, metrics.snapshot().get("profileRebuildRequests"));
    }

    @Test
    void extractionFailureIsIsolatedAndLeavesNoProfileWritten() {
        UUID resumeId = UUID.randomUUID();
        when(resumes.findById(resumeId)).thenReturn(Optional.of(resume(resumeId)));
        when(extractor.extract(anyString())).thenThrow(new ProfileExtractionException("bad json"));

        Optional<CandidateProfileDto> result =
                service.onResumeChanged(userId, resumeId, "RESUME_UPLOADED");

        assertTrue(result.isEmpty());
        verify(profiles, never()).save(any());
        verify(versions, never()).save(any());
        assertEquals(1L, metrics.snapshot().get("profileGenerationFailure"));
    }

    @Test
    void backfillUserWithNoResumeReportsSkippedNoResume() {
        when(resumes.findByUserIdOrderByCreatedAtDesc(userId)).thenReturn(List.of());

        assertEquals(CandidateProfileService.BackfillOutcome.SKIPPED_NO_RESUME,
                service.backfillUser(userId));
        verify(extractor, never()).extract(anyString());
        verify(profiles, never()).save(any());
    }

    @Test
    void backfillUserWithReasonRecordsThatReasonOnTheVersion() {
        UUID resumeId = UUID.randomUUID();
        when(resumes.findByUserIdOrderByCreatedAtDesc(userId)).thenReturn(List.of(resume(resumeId)));
        when(profiles.findByUserId(userId)).thenReturn(Optional.empty());
        when(extractor.extract(anyString())).thenReturn(intelligence());

        assertEquals(CandidateProfileService.BackfillOutcome.GENERATED,
                service.backfillUser(userId, CandidateProfileService.REASON_SCHEDULED_REBUILD));

        org.mockito.ArgumentCaptor<CandidateProfileVersion> ver =
                org.mockito.ArgumentCaptor.forClass(CandidateProfileVersion.class);
        verify(versions).save(ver.capture());
        assertEquals("SCHEDULED_REBUILD", ver.getValue().getReason());
    }

    @Test
    void backfillUserWithNoExistingProfileGenerates() {
        UUID resumeId = UUID.randomUUID();
        when(resumes.findByUserIdOrderByCreatedAtDesc(userId)).thenReturn(List.of(resume(resumeId)));
        when(profiles.findByUserId(userId)).thenReturn(Optional.empty());
        when(extractor.extract(anyString())).thenReturn(intelligence());

        assertEquals(CandidateProfileService.BackfillOutcome.GENERATED,
                service.backfillUser(userId));
        verify(extractor, times(1)).extract(anyString());
        verify(profiles, times(1)).save(any());
    }

    @Test
    void targetRolesUnionPreferredRolesFirstThenAiInferred() {
        UUID resumeId = UUID.randomUUID();
        when(resumes.findById(resumeId)).thenReturn(Optional.of(resume(resumeId)));
        when(profiles.findByUserId(userId)).thenReturn(Optional.empty());
        when(extractor.extract(anyString())).thenReturn(intelligence());
        when(preferences.get(userId)).thenReturn(new CandidatePreferencesDto(
                List.of(), List.of(), List.of("Principal Engineer"), List.of(),
                false, false, false, false, false, null, null, null, null));

        CandidateProfileDto dto = service.onResumeChanged(userId, resumeId, "RESUME_UPLOADED").orElseThrow();

        assertEquals("Principal Engineer", dto.targetRoles().get(0), "user-specified role ranks first");
        assertTrue(dto.targetRoles().contains("Solution Architect"), "AI-inferred role still included");
    }

    // ── Phase 2 — evidence-classified AI/Agentic expertise ──────────────────────────

    private AiEvidenceEntry evidence(String tech, TechnologyDomain domain, String quote, AiEvidenceEntry.VerbSignal verb) {
        return new AiEvidenceEntry(tech, domain, quote, verb);
    }

    private CandidateProfile regenerateAndCapture(CandidateProfileService svc, List<AiEvidenceEntry> aiEvidence) {
        UUID resumeId = UUID.randomUUID();
        when(resumes.findById(resumeId)).thenReturn(Optional.of(resume(resumeId)));
        when(profiles.findByUserId(userId)).thenReturn(Optional.empty());
        when(extractor.extract(anyString())).thenReturn(intelligence(aiEvidence));

        svc.onResumeChanged(userId, resumeId, "RESUME_UPLOADED");

        org.mockito.ArgumentCaptor<CandidateProfile> saved = org.mockito.ArgumentCaptor.forClass(CandidateProfile.class);
        verify(profiles).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void flagOffLeavesAiExpertiseFieldsNullEvenWithEvidencePresent() {
        List<AiEvidenceEntry> ev = List.of(evidence("LangGraph", TechnologyDomain.AGENTIC_AI,
                "Architected a production LangGraph platform", AiEvidenceEntry.VerbSignal.ARCHITECTED));
        CandidateProfile saved = regenerateAndCapture(service(false), ev);
        assertNull(saved.getAiExpertiseLevel());
        assertNull(saved.getAgenticAiExpertiseLevel());
        assertNull(saved.getAiEvidenceJson());
    }

    @Test
    void mentionedOnlyRollsUpToFamiliarNotExpert() {
        // Edge case 1: merely mentioning "AI" must not become EXPERT.
        List<AiEvidenceEntry> ev = List.of(evidence("AI", TechnologyDomain.AI_ML,
                "Skills: AI, Java, SQL", AiEvidenceEntry.VerbSignal.MENTIONED));
        CandidateProfile saved = regenerateAndCapture(service(true), ev);
        assertEquals(AiExpertiseLevel.FAMILIAR.name(), saved.getAiExpertiseLevel());
    }

    @Test
    void usedOpenAiApiRollsUpToPractitionerAtMost() {
        // Edge case 2.
        List<AiEvidenceEntry> ev = List.of(evidence("OpenAI", TechnologyDomain.AI_ML,
                "Used OpenAI API for text generation", AiEvidenceEntry.VerbSignal.USED));
        CandidateProfile saved = regenerateAndCapture(service(true), ev);
        assertEquals(AiExpertiseLevel.PRACTITIONER.name(), saved.getAiExpertiseLevel());
    }

    @Test
    void builtProductionRagPipelineRollsUpToPractitioner() {
        // Edge case 3.
        List<AiEvidenceEntry> ev = List.of(evidence("RAG", TechnologyDomain.AGENTIC_AI,
                "Built production RAG pipeline", AiEvidenceEntry.VerbSignal.BUILT));
        CandidateProfile saved = regenerateAndCapture(service(true), ev);
        assertEquals(AiExpertiseLevel.PRACTITIONER.name(), saved.getAgenticAiExpertiseLevel());
    }

    @Test
    void builtMultiAgentLangGraphPlatformRollsUpToPractitioner() {
        // Edge case 4.
        List<AiEvidenceEntry> ev = List.of(evidence("LangGraph", TechnologyDomain.AGENTIC_AI,
                "Built a multi-agent LangGraph platform", AiEvidenceEntry.VerbSignal.BUILT));
        CandidateProfile saved = regenerateAndCapture(service(true), ev);
        assertEquals(AiExpertiseLevel.PRACTITIONER.name(), saved.getAgenticAiExpertiseLevel());
    }

    @Test
    void architectedProductionLangGraphMcpPlatformRollsUpToExpert() {
        // Edge case 5.
        List<AiEvidenceEntry> ev = List.of(
                evidence("LangGraph", TechnologyDomain.AGENTIC_AI,
                        "Architected production LangGraph/MCP platform", AiEvidenceEntry.VerbSignal.ARCHITECTED),
                evidence("MCP", TechnologyDomain.AGENTIC_AI,
                        "Architected production LangGraph/MCP platform", AiEvidenceEntry.VerbSignal.ARCHITECTED));
        CandidateProfile saved = regenerateAndCapture(service(true), ev);
        assertEquals(AiExpertiseLevel.EXPERT.name(), saved.getAgenticAiExpertiseLevel());
    }

    @Test
    void strongAiMlEvidenceWithNoAgenticEvidenceLeavesAgenticLevelNone() {
        // Edge case 6.
        List<AiEvidenceEntry> ev = List.of(evidence("LLM", TechnologyDomain.AI_ML,
                "Architected a production LLM inference platform", AiEvidenceEntry.VerbSignal.ARCHITECTED));
        CandidateProfile saved = regenerateAndCapture(service(true), ev);
        assertEquals(AiExpertiseLevel.EXPERT.name(), saved.getAiExpertiseLevel());
        assertEquals(AiExpertiseLevel.NONE.name(), saved.getAgenticAiExpertiseLevel());
    }

    @Test
    void strongAgenticEvidenceWithNoAiMlEvidenceLeavesAiLevelReflectingOnlyAiMlEvidence() {
        // Edge case 7 — AI level must reflect ONLY actual AI_ML evidence, never borrow from Agentic.
        List<AiEvidenceEntry> ev = List.of(evidence("LangGraph", TechnologyDomain.AGENTIC_AI,
                "Architected a production LangGraph platform", AiEvidenceEntry.VerbSignal.ARCHITECTED));
        CandidateProfile saved = regenerateAndCapture(service(true), ev);
        assertEquals(AiExpertiseLevel.NONE.name(), saved.getAiExpertiseLevel());
        assertEquals(AiExpertiseLevel.EXPERT.name(), saved.getAgenticAiExpertiseLevel());
    }

    @Test
    void multipleEvidenceEntriesRollUpToDeterministicMax() {
        // Edge case 8.
        List<AiEvidenceEntry> ev = List.of(
                evidence("AI", TechnologyDomain.AI_ML, "Skills: AI", AiEvidenceEntry.VerbSignal.MENTIONED),
                evidence("ML", TechnologyDomain.AI_ML, "Used ML libraries", AiEvidenceEntry.VerbSignal.USED),
                evidence("LLM", TechnologyDomain.AI_ML, "Architected an LLM platform", AiEvidenceEntry.VerbSignal.ARCHITECTED));
        CandidateProfile saved = regenerateAndCapture(service(true), ev);
        assertEquals(AiExpertiseLevel.EXPERT.name(), saved.getAiExpertiseLevel(), "max across entries must win");
    }

    @Test
    void invalidEvidenceNeverAccidentallyProducesExpert() {
        // Edge case 9 — malformed entries (blank/null quote) are silently excluded from the rollup.
        List<AiEvidenceEntry> ev = new ArrayList<>();
        ev.add(evidence("LangGraph", TechnologyDomain.AGENTIC_AI, "", AiEvidenceEntry.VerbSignal.ARCHITECTED));
        ev.add(null);
        CandidateProfile saved = regenerateAndCapture(service(true), ev);
        assertEquals(AiExpertiseLevel.NONE.name(), saved.getAgenticAiExpertiseLevel());
    }

    @Test
    void noEvidenceAtAllProducesNoneForBothLevels() {
        CandidateProfile saved = regenerateAndCapture(service(true), List.of());
        assertEquals(AiExpertiseLevel.NONE.name(), saved.getAiExpertiseLevel());
        assertEquals(AiExpertiseLevel.NONE.name(), saved.getAgenticAiExpertiseLevel());
    }

    @Test
    void evidenceJsonPersistsAndRoundTripsThroughPreferencesOnlyRemerge() {
        // Persistence mapping + migration-compatibility check: the JSON written on a resume
        // regeneration must reconstruct correctly on a subsequent no-LLM preferences-only remerge.
        List<AiEvidenceEntry> ev = List.of(evidence("RAG", TechnologyDomain.AGENTIC_AI,
                "Built production RAG pipeline", AiEvidenceEntry.VerbSignal.BUILT));
        CandidateProfile saved = regenerateAndCapture(service(true), ev);
        assertNotNull(saved.getAiEvidenceJson());

        when(profiles.findByUserId(userId)).thenReturn(Optional.of(saved));
        CandidateProfileService svc = service(true);
        svc.onPreferencesChanged(userId);

        org.mockito.ArgumentCaptor<CandidateProfile> reSaved = org.mockito.ArgumentCaptor.forClass(CandidateProfile.class);
        verify(profiles, times(2)).save(reSaved.capture());
        assertEquals(AiExpertiseLevel.PRACTITIONER.name(), reSaved.getValue().getAgenticAiExpertiseLevel(),
                "re-derived from the round-tripped evidence JSON, without a second LLM call");
        // Exactly one LLM call total — from the initial resume regeneration. The preferences-only
        // remerge that follows must not trigger a second one.
        verify(extractor, times(1)).extract(anyString());
    }
}
