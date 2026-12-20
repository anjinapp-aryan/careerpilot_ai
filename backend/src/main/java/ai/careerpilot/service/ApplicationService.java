package ai.careerpilot.service;

import ai.careerpilot.domain.Application;
import ai.careerpilot.repo.ApplicationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class ApplicationService {

    private final ApplicationRepository apps;
    private final ai.careerpilot.repo.JobRepository jobs;
    private final ai.careerpilot.repo.ResumeRepository resumes;

    public ApplicationService(ApplicationRepository apps, ai.careerpilot.repo.JobRepository jobs,
                              ai.careerpilot.repo.ResumeRepository resumes) {
        this.apps = apps;
        this.jobs = jobs;
        this.resumes = resumes;
    }

    /**
     * Client-facing create: the server fixes id/userId/orgId and never accepts scores. The job must
     * be visible to the caller (global pool job or own org's) and any resume must be the caller's own;
     * otherwise 404 / 403 respectively (no existence oracle for foreign jobs).
     */
    @Transactional
    public Application createFromRequest(UUID userId, UUID orgId, ai.careerpilot.api.dto.CreateApplicationRequest r) {
        jobs.findById(r.jobId())
                .filter(j -> j.getOrgId() == null || j.getOrgId().equals(orgId))
                .orElseThrow(() -> new java.util.NoSuchElementException("Job not found"));
        if (r.resumeId() != null) {
            var resume = resumes.findById(r.resumeId())
                    .orElseThrow(() -> new java.util.NoSuchElementException("Resume not found"));
            if (!userId.equals(resume.getUserId())) throw new java.util.NoSuchElementException("Resume not found");
        }
        Application a = new Application();
        a.setJobId(r.jobId());
        a.setResumeId(r.resumeId());
        a.setStatus(r.status());
        a.setNotes(r.notes());
        a.setNextAction(r.nextAction());
        a.setNextActionAt(r.nextActionAt());
        if (r.favorite() != null) a.setFavorite(r.favorite());
        if (r.priority() != null && !r.priority().isBlank()) a.setPriority(r.priority());
        return create(userId, orgId, a);
    }

    @Transactional
    public Application create(UUID userId, UUID orgId, Application body) {
        body.setId(null); // never merge onto an existing row
        body.setUserId(userId);
        body.setOrgId(orgId);
        if (body.getStatus() == null) body.setStatus("SAVED");
        return apps.save(body);
    }

    @Transactional
    public Application updateStatus(UUID userId, UUID id, String status, String notes) {
        Application a = apps.findById(id).orElseThrow();
        if (!a.getUserId().equals(userId)) throw new SecurityException("forbidden");
        if (status != null) a.setStatus(status);
        if (notes != null) a.setNotes(notes);
        return a;
    }

    /**
     * Application Command Center — additive PATCH support for favorite/priority/archived on top of
     * the existing status/notes fields. Any field left {@code null} in the body is left untouched,
     * so the existing "just move a status" and "just edit notes" call shapes keep working byte-for-byte.
     */
    @Transactional
    public Application updateFields(UUID userId, UUID id, String status, String notes,
                                    Boolean favorite, String priority, Boolean archived) {
        Application a = apps.findById(id).orElseThrow();
        if (!a.getUserId().equals(userId)) throw new SecurityException("forbidden");
        if (status != null) a.setStatus(status);
        if (notes != null) a.setNotes(notes);
        if (favorite != null) a.setFavorite(favorite);
        if (priority != null) a.setPriority(priority);
        if (archived != null) a.setArchived(archived);
        return a;
    }

    /** Application Command Center — bulk "NEXT_ACTION" support: sets an in-app due date/action. */
    @Transactional
    public Application updateNextAction(UUID userId, UUID id, String nextAction, Instant nextActionAt) {
        Application a = apps.findById(id).orElseThrow();
        if (!a.getUserId().equals(userId)) throw new SecurityException("forbidden");
        a.setNextAction(nextAction);
        a.setNextActionAt(nextActionAt);
        return a;
    }

    /** Application Command Center — bulk "RESUME" support: reassigns resumeId only, never triggers AI. */
    @Transactional
    public Application reassignResume(UUID userId, UUID id, UUID resumeId) {
        Application a = apps.findById(id).orElseThrow();
        if (!a.getUserId().equals(userId)) throw new SecurityException("forbidden");
        a.setResumeId(resumeId);
        return a;
    }

    public List<Application> listForUser(UUID userId) {
        return apps.findByUserIdOrderByCreatedAtDesc(userId);
    }

    public long countByStatus(UUID userId, String status) {
        return apps.countByUserIdAndStatus(userId, status);
    }

    public Application getOwned(UUID userId, UUID id) {
        Application a = apps.findById(id).orElseThrow();
        if (!a.getUserId().equals(userId)) throw new SecurityException("forbidden");
        return a;
    }
}
