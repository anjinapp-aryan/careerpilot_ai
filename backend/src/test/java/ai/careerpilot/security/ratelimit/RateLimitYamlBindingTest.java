package ai.careerpilot.security.ratelimit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

/** Proves the real application.yml rate-limit block binds (flow maps, ${ENV:default} placeholders). */
class RateLimitYamlBindingTest {

    private RateLimitProperties bind(String yml, String... envKv) throws Exception {
        StandardEnvironment env = new StandardEnvironment();
        for (PropertySource<?> ps : new YamlPropertySourceLoader().load(yml, new ClassPathResource(yml))) {
            env.getPropertySources().addLast(ps);
        }
        for (int i = 0; i < envKv.length; i += 2) {
            env.getSystemProperties().put(envKv[i], envKv[i + 1]);
        }
        return Binder.get(env).bind("security.rate-limit", RateLimitProperties.class).get();
    }

    @Test
    void applicationYmlBindsToDocumentedDefaults() throws Exception {
        RateLimitProperties p = bind("application.yml");
        assertThat(p.isEnabled()).isTrue();
        assertThat(p.getTrustedProxies()).containsExactly("127.0.0.1/32", "::1/128", "172.16.0.0/12");
        assertThat(p.getLogin().getBurst()).isEqualTo(5);
        assertThat(p.getLogin().getSustained()).isEqualTo(30);
        assertThat(p.getLoginAccount().getBurst()).isEqualTo(10);
        assertThat(p.getLoginAccount().getBurstWindowSeconds()).isEqualTo(900);
        assertThat(p.getRegister().getBurst()).isEqualTo(3);
        assertThat(p.getRefresh().getBurst()).isEqualTo(30);
        assertThat(p.getAi().getBurst()).isEqualTo(15);
        assertThat(p.getGeneralUser().getBurst()).isEqualTo(300);
    }

    @Test
    void envOverridesApply() throws Exception {
        RateLimitProperties p = bind("application.yml", "SECURITY_RATE_LIMIT_LOGIN_BURST", "7",
                "SECURITY_RATE_LIMIT_ENABLED", "false");
        assertThat(p.getLogin().getBurst()).isEqualTo(7);
        assertThat(p.isEnabled()).isFalse();
    }
}
