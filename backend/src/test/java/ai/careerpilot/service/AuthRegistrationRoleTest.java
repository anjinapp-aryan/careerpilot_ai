package ai.careerpilot.service;

import ai.careerpilot.api.dto.AuthDtos.RegisterRequest;
import ai.careerpilot.domain.Organization;
import ai.careerpilot.domain.User;
import ai.careerpilot.repo.OrganizationRepository;
import ai.careerpilot.repo.SubscriptionRepository;
import ai.careerpilot.repo.UserRepository;
import ai.careerpilot.security.JwtService;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Phase 1 hardening: public registration must never mint a privileged role. */
class AuthRegistrationRoleTest {

    private final UserRepository users = mock(UserRepository.class);
    private final OrganizationRepository orgs = mock(OrganizationRepository.class);
    private final SubscriptionRepository subs = mock(SubscriptionRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final JwtService jwt = mock(JwtService.class);
    private final AuthService service = new AuthService(users, orgs, subs, encoder, jwt, mock(RefreshTokenService.class), 60L);

    @Test
    void registrationCreatesUserRoleNeverOwnerOrAdmin() {
        when(users.existsByEmail(anyString())).thenReturn(false);
        when(orgs.save(any(Organization.class))).thenAnswer(i -> {
            Organization o = i.getArgument(0);
            o.setId(UUID.randomUUID());
            return o;
        });
        when(encoder.encode(anyString())).thenReturn("hash");
        when(users.save(any(User.class))).thenAnswer(i -> {
            User u = i.getArgument(0);
            u.setId(UUID.randomUUID());
            return u;
        });
        service.register(new RegisterRequest("Org", "new@x.com", "password123", "New User"));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).save(saved.capture());
        assertThat(saved.getValue().getRole()).isEqualTo("USER");
    }

    @Test
    void registerRequestCannotCarryARole() throws Exception {
        assertThat(Arrays.stream(RegisterRequest.class.getRecordComponents()).map(c -> c.getName()))
                .doesNotContain("role", "roles", "authorities", "admin", "isAdmin");
        ObjectMapper m = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        RegisterRequest r = m.readValue("""
                {"organizationName":"O","email":"a@b.com","password":"password123",
                 "fullName":"F","role":"ADMIN"}""", RegisterRequest.class);
        assertThat(r.toString()).doesNotContain("ADMIN");
    }
}
