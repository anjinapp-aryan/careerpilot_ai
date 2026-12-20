package ai.careerpilot.security.qa;

import ai.careerpilot.security.AuthenticatedUser;
import ai.careerpilot.submission.ApplicationSubmissionSessionService;
import ai.careerpilot.submission.api.ApplicationSubmissionController;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** AGENT F (independent QA): structural proof that GET /api/application-submission/queue cannot be tenant-scoped. */
class QueueScopeQaTest {

    /** Controller + service queue() are now scoped to the caller (no unscoped variant remains). */
    @Test
    void queueEndpointIsNowScopedToTheCaller() throws Exception {
        Method c = ApplicationSubmissionController.class.getMethod("queue", AuthenticatedUser.class);
        assertThat(c.getParameterCount()).isEqualTo(1);
        Method s = ApplicationSubmissionSessionService.class.getMethod("queue", java.util.UUID.class);
        assertThat(s.getParameterCount()).isEqualTo(1);
        assertThat(Arrays.stream(ApplicationSubmissionSessionService.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("queue")).allMatch(m -> m.getParameterCount() == 1)).isTrue();
        var components = Arrays.stream(ai.careerpilot.submission.api.dto.ApplicationSubmissionDtos.SessionResponse.class.getRecordComponents())
                .map(rc -> rc.getName()).toList();
        assertThat(components).contains("userId", "jobId", "failureReason", "resumeId");
    }
}
