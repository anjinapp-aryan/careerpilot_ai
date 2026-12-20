package ai.careerpilot.api.dto;

import ai.careerpilot.domain.Job;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code POST /api/jobs} (manually added, org-scoped job). Replaces binding the
 * {@link Job} JPA entity directly: with the entity as the body a client could supply {@code id}
 * (turning the {@code save} into a merge that overwrites an existing row — including another
 * org's or a discovered-pool job), {@code orgId}, or any ingestion/enrichment column.
 *
 * <p>Only descriptive, user-authored fields are accepted. Unknown JSON properties are ignored
 * (Jackson default in this app), so existing clients that echo extra fields keep working.
 */
public record CreateJobRequest(
        @NotNull @Size(max = 255) String title,
        @NotNull @Size(max = 255) String company,
        @Size(max = 255) String location,
        @NotNull @Size(max = 50_000) String description,
        @Size(max = 255) String salaryRange,
        @Size(max = 1000) String externalUrl,
        @Size(max = 255) String country,
        @Size(max = 255) String city,
        Boolean remote,
        @Size(max = 4000) String skills) {

    /** Builds a fresh, unpersisted entity: id/orgId/source/ingestion fields are never client-set. */
    public Job toNewEntity() {
        Job j = new Job();
        j.setTitle(title);
        j.setCompany(company);
        j.setLocation(location);
        j.setDescription(description);
        j.setSalaryRange(salaryRange);
        j.setExternalUrl(externalUrl);
        j.setCountry(country);
        j.setCity(city);
        j.setRemote(remote);
        j.setSkills(skills);
        return j;
    }
}
