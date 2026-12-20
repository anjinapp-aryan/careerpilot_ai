package ai.careerpilot.api;

import ai.careerpilot.api.dto.AuthDtos.AuthResponse;
import ai.careerpilot.api.dto.AuthDtos.LogoutRequest;
import ai.careerpilot.api.dto.AuthDtos.RefreshRequest;
import ai.careerpilot.security.AuthenticatedUser;
import ai.careerpilot.service.AuditService;
import ai.careerpilot.service.AuthService;
import ai.careerpilot.service.AuthService.RefreshResult;
import ai.careerpilot.service.RefreshTokenService.Outcome;
import ai.careerpilot.service.RefreshTokenService.Status;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthControllerSessionTest {

    final AuthService auth = mock(AuthService.class);
    final AuditService audit = mock(AuditService.class);
    final AuthController c = new AuthController(auth, audit);
    final MockHttpServletRequest http = new MockHttpServletRequest();
    final UUID uid = UUID.randomUUID(), oid = UUID.randomUUID();

    Outcome out(Status s) { return new Outcome(s, null, null, uid); }

    @Test
    void refreshSuccessReturnsNewPairAndAuditsRefresh() {
        var resp = new AuthResponse("acc", "Bearer", 15, uid, oid, "a@b.com", "USER", "A", "ref2");
        when(auth.refresh(eq("ref1"), any())).thenReturn(new RefreshResult(resp, new Outcome(Status.ROTATED, "ref2", null, uid)));
        var r = c.refresh(new RefreshRequest("ref1"), http);
        assertThat(r.getBody().refreshToken()).isEqualTo("ref2");
        verify(audit).log(eq(oid), eq(uid), eq("a@b.com"), eq("TOKEN_REFRESHED"), any(), any(), any(), any());
    }

    @Test
    void everyFailureModeIsTheSameGeneric401() {
        for (Status s : new Status[]{Status.INVALID, Status.REUSE_WITHIN_GRACE, Status.REUSE_DETECTED, Status.USER_INACTIVE}) {
            when(auth.refresh(any(), any())).thenReturn(new RefreshResult(null, out(s)));
            assertThatThrownBy(() -> c.refresh(new RefreshRequest("x"), http))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                        assertThat(e.getStatusCode().value()).isEqualTo(401);
                        assertThat(e.getReason()).isEqualTo("Invalid or expired session");
                    });
        }
    }

    @Test
    void reuseDetectionIsAuditedButOtherFailuresAreNot() {
        when(auth.refresh(any(), any())).thenReturn(new RefreshResult(null, out(Status.INVALID)));
        assertThatThrownBy(() -> c.refresh(new RefreshRequest("x"), http)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(audit);

        when(auth.refresh(any(), any())).thenReturn(new RefreshResult(null, out(Status.REUSE_DETECTED)));
        assertThatThrownBy(() -> c.refresh(new RefreshRequest("x"), http)).isInstanceOf(ResponseStatusException.class);
        verify(audit).log(isNull(), eq(uid), isNull(), eq("REFRESH_REUSE_DETECTED"), any(), any(), any(), any());
    }

    @Test
    void auditMetadataNeverContainsTokens() {
        when(auth.refresh(any(), any())).thenReturn(new RefreshResult(null, out(Status.REUSE_DETECTED)));
        assertThatThrownBy(() -> c.refresh(new RefreshRequest("SECRET-TOKEN-VALUE"), http)).isInstanceOf(ResponseStatusException.class);
        verify(audit, never()).log(any(), any(), any(), any(), any(), contains("SECRET"), any(), any());
        verify(audit, never()).log(any(), any(), contains("SECRET"), any(), any(), any(), any(), any());
    }

    @Test
    void logoutIsAlways204EvenForUnknownTokenOrMissingBody() {
        when(auth.logout("unknown")).thenReturn(Optional.empty());
        assertThat(c.logout(new LogoutRequest("unknown"), http).getStatusCode().value()).isEqualTo(204);
        assertThat(c.logout(null, http).getStatusCode().value()).isEqualTo(204);
        verifyNoInteractions(audit);
    }

    @Test
    void logoutOfKnownTokenIsAudited() {
        when(auth.logout("known")).thenReturn(Optional.of(uid));
        assertThat(c.logout(new LogoutRequest("known"), http).getStatusCode().value()).isEqualTo(204);
        verify(audit).log(isNull(), eq(uid), isNull(), eq("LOGOUT"), any(), any(), any(), any());
    }

    @Test
    void logoutAllRequiresAuthentication() {
        assertThatThrownBy(() -> c.logoutAll(null, http))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(401));
        verifyNoInteractions(auth);
    }

    @Test
    void logoutAllRevokesCallersSessions() {
        when(auth.logoutAll(uid)).thenReturn(3);
        var me = new AuthenticatedUser(uid, oid, "a@b.com", "USER");
        assertThat(c.logoutAll(me, http).getStatusCode().value()).isEqualTo(204);
        verify(auth).logoutAll(uid);
        verify(audit).log(eq(oid), eq(uid), eq("a@b.com"), eq("LOGOUT_ALL"), any(), any(), any(), any());
    }
}
