package ai.careerpilot.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * The single place every agent-service HTTP client is built, so the service-to-service
 * credential is attached uniformly. The Python agent-service rejects any request (except
 * {@code /health}) that lacks the shared secret in {@value #HEADER_NAME}.
 *
 * <p>Failure policy: with the {@code prod} profile active and no token configured the
 * application <b>fails to start</b>. Booting a prod backend that can only produce 401s
 * from the agent-service would surface as confusing runtime errors on the first workflow
 * run, hours after deploy; failing fast is cheaper. Outside prod a missing token only logs
 * a warning, so local dev against an agent-service started with
 * {@code AGENT_SERVICE_AUTH_DISABLED=true} keeps working.
 *
 * <p>The token value is never logged.
 */
@Component
public class AgentServiceWebClientFactory {

    public static final String HEADER_NAME = "X-Internal-Auth";
    public static final int MIN_TOKEN_LENGTH = 32;

    private static final Logger log = LoggerFactory.getLogger(AgentServiceWebClientFactory.class);

    private final String token;

    public AgentServiceWebClientFactory(
            @Value("${agent.service.token:}") String token,
            Environment env) {
        this.token = token == null ? "" : token.trim();
        boolean prod = env.acceptsProfiles(Profiles.of("prod"));
        if (this.token.isEmpty()) {
            if (prod) {
                throw new IllegalStateException(
                        "AGENT_SERVICE_TOKEN (agent.service.token) must be set in the prod profile; "
                                + "agent-service rejects unauthenticated calls");
            }
            log.warn("agent.service.token is not set: calls to agent-service will be sent "
                    + "WITHOUT credentials (only works if agent-service runs with "
                    + "AGENT_SERVICE_AUTH_DISABLED=true — never in production)");
        } else if (this.token.length() < MIN_TOKEN_LENGTH) {
            if (prod) {
                throw new IllegalStateException(
                        "agent.service.token must be at least " + MIN_TOKEN_LENGTH + " characters");
            }
            log.warn("agent.service.token is shorter than {} characters", MIN_TOKEN_LENGTH);
        }
    }

    public WebClient build(String baseUrl) {
        WebClient.Builder builder = WebClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE);
        if (!token.isEmpty()) {
            builder.filter(ExchangeFilterFunction.ofRequestProcessor(req ->
                    reactor.core.publisher.Mono.just(
                            org.springframework.web.reactive.function.client.ClientRequest.from(req)
                                    .header(HEADER_NAME, token).build())));
        }
        return builder.build();
    }
}
