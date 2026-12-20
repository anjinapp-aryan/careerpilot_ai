package ai.careerpilot.agent;

import ai.careerpilot.skillgap.SkillGapAgentServiceClient;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentServiceAuthHeaderTest {

    private static final String TOKEN = "unit-test-token-0123456789abcdef0123456789";

    private HttpServer server;
    private final List<String> seenAuth = new CopyOnWriteArrayList<>();
    private final List<String> seenPaths = new CopyOnWriteArrayList<>();
    private ListAppender<ILoggingEvent> logs;
    private Logger root;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            seenPaths.add(ex.getRequestURI().getPath());
            seenAuth.add(String.valueOf(ex.getRequestHeaders().getFirst(AgentServiceWebClientFactory.HEADER_NAME)));
            // One permissive body satisfying AgentRunResponse, WorkflowDispatchResponse and
            // SkillGapAgentResponse (extra properties are ignored by Jackson here).
            byte[] body = ("{\"thread_id\":\"t1\",\"status\":\"completed\",\"state\":{},"
                    + "\"durationMs\":1,\"readinessScore\":1,\"confidence\":0.5,"
                    + "\"estimatedCompletionMonths\":1,\"missionProgress\":0.0}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
    }

    @AfterEach
    void stop() {
        root.detachAppender(logs);
        server.stop(0);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private AgentServiceWebClientFactory factory(String token, String... profiles) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profiles);
        return new AgentServiceWebClientFactory(token, env);
    }

    @Test
    void agentClientSendsHeaderOnEveryCallAndNeverLogsToken() {
        AgentServiceClient client = new AgentServiceClient(baseUrl(), 5000, factory(TOKEN));
        client.startRun(Map.of("user_id", "u"));
        client.getRun("t1");
        client.resumeRun("t1", "approved", "ok");
        client.startWorkflowRun("WF", Map.of("execution_id", "e"));

        assertThat(seenAuth).hasSize(4).containsOnly(TOKEN);
        assertThat(logs.list).noneMatch(e -> e.getFormattedMessage().contains(TOKEN));
    }

    @Test
    void skillGapClientSendsHeader() {
        SkillGapAgentServiceClient client = new SkillGapAgentServiceClient(baseUrl(), 5000, factory(TOKEN));
        client.startRun(Map.of("execution_id", "e"));
        assertThat(seenPaths).containsExactly("/skill-gap/runs");
        assertThat(seenAuth).containsExactly(TOKEN);
        assertThat(logs.list).noneMatch(e -> e.getFormattedMessage().contains(TOKEN));
    }

    @Test
    void noHeaderWhenTokenBlankOutsideProd() {
        AgentServiceClient client = new AgentServiceClient(baseUrl(), 5000, factory(""));
        client.getRun("t1");
        assertThat(seenAuth).containsExactly("null");
    }

    @Test
    void prodProfileFailsStartupWithoutToken() {
        assertThatThrownBy(() -> factory("", "prod")).isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(TOKEN);
        assertThatThrownBy(() -> factory("short", "prod")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void prodProfileAcceptsValidToken() {
        assertThat(factory(TOKEN, "prod")).isNotNull();
    }
}
