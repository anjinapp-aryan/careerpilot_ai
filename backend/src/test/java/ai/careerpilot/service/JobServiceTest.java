package ai.careerpilot.service;

import ai.careerpilot.discovery.relevance.CareerRelevanceEvaluator;
import ai.careerpilot.discovery.relevance.CareerThresholdPolicy;
import ai.careerpilot.domain.Job;
import ai.careerpilot.jobdiscovery.CandidateSignalResolver;
import ai.careerpilot.jobdiscovery.RoleExclusionFilter;
import ai.careerpilot.jobdiscovery.international.InternationalEligibilityFilter;
import ai.careerpilot.jobdiscovery.scope.JobScopeStrategyResolver;
import ai.careerpilot.repo.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Covers {@link JobService#getByIds} — the fix for Saved/Applied not resolving discovered-pool
 * jobs (org_id IS NULL, so {@link JobRepository#findByIdAndOrgId} can never match them).
 */
class JobServiceTest {

    private JobRepository jobs;
    private JobService service;

    @BeforeEach
    void setUp() {
        jobs = mock(JobRepository.class);
        service = new JobService(
                jobs,
                mock(JobScopeStrategyResolver.class),
                mock(RoleExclusionFilter.class),
                mock(CandidateSignalResolver.class),
                mock(CareerRelevanceEvaluator.class),
                mock(CareerThresholdPolicy.class),
                mock(InternationalEligibilityFilter.class),
                75,
                false,
                false,
                false);
    }

    @Test
    void getByIdsReturnsEmptyListForEmptyInput() {
        List<Job> result = service.getByIds(UUID.randomUUID(), List.of());

        assertTrue(result.isEmpty());
        verifyNoInteractions(jobs);
    }

    @Test
    void getByIdsDelegatesToRepositoryFindAllById() {
        UUID orgScoped = UUID.randomUUID();
        UUID discovered = UUID.randomUUID();
        UUID myOrg = UUID.randomUUID();
        Job orgJob = Job.builder().id(orgScoped).orgId(myOrg).title("Org job").company("Acme").description("d").build();
        Job discoveredJob = Job.builder().id(discovered).title("Discovered job").company("Globex").description("d").build();
        when(jobs.findAllById(List.of(orgScoped, discovered))).thenReturn(List.of(orgJob, discoveredJob));

        List<Job> result = service.getByIds(myOrg, List.of(orgScoped, discovered));

        assertEquals(2, result.size());
        assertTrue(result.contains(orgJob));
        assertTrue(result.contains(discoveredJob));
    }

    @Test
    void getByIdsOmitsJobsOfOtherOrgs() {
        UUID myOrg = UUID.randomUUID();
        UUID otherOrg = UUID.randomUUID();
        Job mine = Job.builder().id(UUID.randomUUID()).orgId(myOrg).title("t").company("c").description("d").build();
        Job foreign = Job.builder().id(UUID.randomUUID()).orgId(otherOrg).title("t").company("c").description("d").build();
        Job pool = Job.builder().id(UUID.randomUUID()).title("t").company("c").description("d").build();
        List<UUID> ids = List.of(mine.getId(), foreign.getId(), pool.getId());
        when(jobs.findAllById(ids)).thenReturn(List.of(mine, foreign, pool));

        List<Job> result = service.getByIds(myOrg, ids);

        assertEquals(List.of(mine, pool), result);
    }

    @Test
    void requireVisibleRejectsForeignOrgJobAsNotFound() {
        UUID myOrg = UUID.randomUUID();
        Job foreign = Job.builder().id(UUID.randomUUID()).orgId(UUID.randomUUID()).title("t").company("c").description("d").build();
        when(jobs.findById(foreign.getId())).thenReturn(java.util.Optional.of(foreign));

        assertThrows(java.util.NoSuchElementException.class, () -> service.requireVisible(myOrg, foreign.getId()));
    }
}
