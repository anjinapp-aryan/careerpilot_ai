package ai.careerpilot.security.qa;

import ai.careerpilot.api.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** AGENT F (independent QA): what the REAL GlobalExceptionHandler does with malformed client input. */
class ErrorLeakQaTest {

    record Body(UUID jobId, int n) {}

    @RestController
    static class C {
        @PostMapping("/t") String post(@RequestBody Body b) { return "ok"; }
        @GetMapping("/t/{id}") String get(@PathVariable UUID id) { return "ok"; }
        @GetMapping("/q") String q(@RequestParam int n) { return "ok"; }
        @GetMapping("/user-facing") String uf() { throw new IllegalStateException("Run is not awaiting approval"); }
        @GetMapping("/boom") String boom() { throw new IllegalStateException("could not execute statement; SQL [insert into secret_table]; constraint [uk_users_email]"); }
    }

    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new C()).setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void malformedJsonIsNow400WithoutParserOrTypeInternals() throws Exception {
        var r = mvc.perform(post("/t").contentType(MediaType.APPLICATION_JSON).content("{\"jobId\":\"not-a-uuid\",\"n\":1}")).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(400);
        assertThat(r.getContentAsString()).doesNotContain("java.util.UUID").doesNotContain("not-a-uuid");
        assertThat(r.getContentAsString()).contains("\"timestamp\"").contains("\"status\":400").contains("\"error\"").contains("\"message\"");
    }

    @Test
    void badPathVariableAndMissingParamAreNow400() throws Exception {
        assertThat(mvc.perform(get("/t/xyz")).andReturn().getResponse().getStatus()).isEqualTo(400);
        assertThat(mvc.perform(get("/q")).andReturn().getResponse().getStatus()).isEqualTo(400);
        assertThat(mvc.perform(get("/q?n=abc")).andReturn().getResponse().getContentAsString()).doesNotContain("required type");
    }

    @Test
    void conflictHandlerNoLongerEchoesInternalLookingMessages() throws Exception {
        var r = mvc.perform(get("/boom")).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(409);
        assertThat(r.getContentAsString()).doesNotContain("secret_table").doesNotContain("uk_users_email");
    }

    @Test
    void deliberateUserFacingConflictMessageIsKept() throws Exception {
        var r = mvc.perform(get("/user-facing")).andReturn().getResponse();
        assertThat(r.getContentAsString()).contains("Run is not awaiting approval");
    }
}
