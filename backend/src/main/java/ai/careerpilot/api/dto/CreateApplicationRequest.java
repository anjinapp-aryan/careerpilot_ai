package ai.careerpilot.api.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

/**
 * Request body for {@code POST /api/applications}. Replaces binding the {@code Application} JPA
 * entity: a client-supplied {@code id} turned {@code save} into a merge that overwrote (and
 * re-owned) another user's application, and {@code userId}/{@code orgId}/scores were attacker
 * controlled. The server now owns id, userId, orgId, matchScore, atsScore and timestamps; extra
 * JSON properties are ignored.
 */
public record CreateApplicationRequest(
        @NotNull UUID jobId,
        UUID resumeId,
        @Size(max = 32) String status,
        @Size(max = 20_000) String notes,
        @Size(max = 2_000) String nextAction,
        Instant nextActionAt,
        Boolean favorite,
        @Size(max = 16) String priority) {
}
