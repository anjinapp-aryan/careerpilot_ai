package ai.careerpilot.api;

import ai.careerpilot.domain.Application;
import ai.careerpilot.domain.Job;
import ai.careerpilot.domain.Resume;
import ai.careerpilot.repo.ApplicationRepository;
import ai.careerpilot.repo.JobRepository;
import ai.careerpilot.repo.ResumeRepository;
import ai.careerpilot.security.AuthenticatedUser;
import ai.careerpilot.service.ApplicationService;
import ai.careerpilot.service.JobService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.core.MethodParameter;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * IDOR / mass-assignment regression coverage for POST /api/jobs, POST /api/applications and the
 * tenant scoping of GET /api/jobs/by-ids (standalone MockMvc, mocked collaborators, no DB).
 */
class MassAssignmentAndTenantScopingTest {

    private final UUID userId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID victimId = UUID.randomUUID();
    private final UUID victimOrg = UUID.randomUUID();

    private JobService jobService;
    private JobRepository jobRepo;
    private ResumeRepository resumeRepo;
    private ApplicationRepository appRepo;
    private ApplicationService appService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        jobRepo = mock(JobRepository.class);
        resumeRepo = mock(ResumeRepository.class);
        appRepo = mock(ApplicationRepository.class);
        jobService = mock(JobService.class);
        appService = new ApplicationService(appRepo, jobRepo, resumeRepo);
        when(appRepo.save(any(Application.class))).thenAnswer(i -> i.getArgument(0));

        var realJobs = new JobController(jobService, null, null, null, null, null, null, null, null);
        var apps = new ApplicationController(appService, null, null, null);

        HandlerMethodArgumentResolver me = new HandlerMethodArgumentResolver() {
            @Override public boolean supportsParameter(MethodParameter p) {
                return p.getParameterType().equals(AuthenticatedUser.class);
            }
            @Override public Object resolveArgument(MethodParameter p, ModelAndViewContainer m,
                                                    NativeWebRequest r, WebDataBinderFactory b) {
                return new AuthenticatedUser(userId, orgId, "me@example.com", "USER");
            }
        };
        mvc = MockMvcBuilders.standaloneSetup(realJobs, apps)
                .setCustomArgumentResolvers(me)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void createJobIgnoresClientSuppliedIdOrgAndIngestionFields() throws Exception {
        when(jobService.create(any(), any(Job.class))).thenAnswer(i -> i.getArgument(1));

        mvc.perform(post("/api/jobs").contentType(MediaType.APPLICATION_JSON).content("""
                {"id":"%s","orgId":"%s","title":"T","company":"C","description":"D",
                 "source":"adzuna","externalId":"x-1","sourceQuality":"HIGH","location":"Berlin"}
                """.formatted(victimId, victimOrg)))
                .andExpect(status().isOk());

        ArgumentCaptor<Job> cap = ArgumentCaptor.forClass(Job.class);
        verify(jobService).create(org.mockito.ArgumentMatchers.eq(orgId), cap.capture());
        Job j = cap.getValue();
        assertThat(j.getId()).isNull();
        assertThat(j.getOrgId()).isNull();           // service sets the caller's org
        assertThat(j.getSource()).isNull();
        assertThat(j.getExternalId()).isNull();
        assertThat(j.getSourceQuality()).isNull();
        assertThat(j.getTitle()).isEqualTo("T");
        assertThat(j.getLocation()).isEqualTo("Berlin");
    }

    @Test
    void createJobRejectsMissingRequiredFieldsWith400() throws Exception {
        mvc.perform(post("/api/jobs").contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"T\"}"))
                .andExpect(status().isBadRequest());
        verify(jobService, never()).create(any(), any());
    }

    @Test
    void createApplicationCannotOverwriteAnotherUsersRowOrSetOwnership() throws Exception {
        UUID jobId = UUID.randomUUID();
        when(jobRepo.findById(jobId)).thenReturn(Optional.of(
                Job.builder().id(jobId).title("t").company("c").description("d").build())); // pool job

        mvc.perform(post("/api/applications").contentType(MediaType.APPLICATION_JSON).content("""
                {"id":"%s","userId":"%s","orgId":"%s","jobId":"%s","status":"SAVED","matchScore":100,"atsScore":99}
                """.formatted(victimId, victimId, victimOrg, jobId)))
                .andExpect(status().isOk());

        ArgumentCaptor<Application> cap = ArgumentCaptor.forClass(Application.class);
        verify(appRepo).save(cap.capture());
        Application saved = cap.getValue();
        assertThat(saved.getId()).isNull();
        assertThat(saved.getUserId()).isEqualTo(userId);
        assertThat(saved.getOrgId()).isEqualTo(orgId);
        assertThat(saved.getMatchScore()).isNull();
        assertThat(saved.getAtsScore()).isNull();
        assertThat(saved.getJobId()).isEqualTo(jobId);
    }

    @Test
    void createApplicationForForeignOrgJobIs404AndNothingSaved() throws Exception {
        UUID jobId = UUID.randomUUID();
        when(jobRepo.findById(jobId)).thenReturn(Optional.of(
                Job.builder().id(jobId).orgId(victimOrg).title("t").company("c").description("d").build()));

        mvc.perform(post("/api/applications").contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobId\":\"" + jobId + "\"}"))
                .andExpect(status().isNotFound());
        verify(appRepo, never()).save(any());
    }

    @Test
    void createApplicationWithSomeoneElsesResumeIs404() throws Exception {
        UUID jobId = UUID.randomUUID();
        UUID resumeId = UUID.randomUUID();
        when(jobRepo.findById(jobId)).thenReturn(Optional.of(
                Job.builder().id(jobId).title("t").company("c").description("d").build()));
        Resume foreign = new Resume();
        foreign.setUserId(victimId);
        when(resumeRepo.findById(resumeId)).thenReturn(Optional.of(foreign));

        mvc.perform(post("/api/applications").contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobId\":\"" + jobId + "\",\"resumeId\":\"" + resumeId + "\"}"))
                .andExpect(status().isNotFound());
        verify(appRepo, never()).save(any());
    }

    @Test
    void createApplicationRequiresJobId() throws Exception {
        mvc.perform(post("/api/applications").contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"SAVED\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void legacyEntityCreateNeverMergesOntoClientId() {
        Application body = Application.builder().id(victimId).jobId(UUID.randomUUID()).status("SAVED").build();
        Application saved = appService.create(userId, orgId, body);
        assertThat(saved.getId()).isNull();
        assertThat(saved.getUserId()).isEqualTo(userId);
    }

    @Test
    void byIdsPassesCallersOrgToService() throws Exception {
        UUID a = UUID.randomUUID();
        when(jobService.getByIds(orgId, List.of(a))).thenReturn(List.of());
        mvc.perform(get("/api/jobs/by-ids").param("ids", a.toString())).andExpect(status().isOk());
        verify(jobService).getByIds(orgId, List.of(a));
    }

    @Test
    void enrichmentOfForeignOrgJobIs404() throws Exception {
        UUID id = UUID.randomUUID();
        when(jobService.requireVisible(orgId, id)).thenThrow(new java.util.NoSuchElementException());
        mvc.perform(get("/api/jobs/" + id + "/enrichment")).andExpect(status().isNotFound());
    }
}
