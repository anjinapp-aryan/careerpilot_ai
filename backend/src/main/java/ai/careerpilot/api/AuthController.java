package ai.careerpilot.api;

import ai.careerpilot.api.dto.AuthDtos.AuthResponse;
import ai.careerpilot.api.dto.AuthDtos.LoginRequest;
import ai.careerpilot.api.dto.AuthDtos.LogoutRequest;
import ai.careerpilot.api.dto.AuthDtos.RefreshRequest;
import ai.careerpilot.security.AuthenticatedUser;
import ai.careerpilot.service.RefreshTokenService;
import ai.careerpilot.api.dto.AuthDtos.RegisterRequest;
import ai.careerpilot.service.AuditService;
import ai.careerpilot.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final AuditService audit;

    public AuthController(AuthService authService, AuditService audit) {
        this.authService = authService;
        this.audit = audit;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest req, HttpServletRequest httpRequest) {
        AuthResponse resp = authService.register(req, httpRequest.getHeader("User-Agent"));
        audit.log(resp.orgId(), resp.userId(), resp.email(), "USER_REGISTERED", "User", resp.userId().toString(), httpRequest, null);
        return ResponseEntity.ok(resp);
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest httpRequest) {
        try {
            AuthResponse resp = authService.login(req, httpRequest.getHeader("User-Agent"));
            audit.log(resp.orgId(), resp.userId(), resp.email(), "LOGIN_SUCCESS", "User", resp.userId().toString(), httpRequest, null);
            return ResponseEntity.ok(resp);
        } catch (ResponseStatusException e) {
            audit.log(null, null, req.email(), "LOGIN_FAILED", "User", null, httpRequest,
                    Map.of("reason", String.valueOf(e.getCause() != null ? e.getCause().getMessage() : e.getReason())));
            throw e;
        }
    }

    /**
     * Exchanges a refresh token for a new access + refresh token (rotation). Every failure mode —
     * unknown, expired, revoked, replayed, disabled user — returns the same generic 401 so the
     * response never reveals which one it was; the distinction goes to the audit log only.
     */
    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(@Valid @RequestBody RefreshRequest req, HttpServletRequest httpRequest) {
        AuthService.RefreshResult r = authService.refresh(req.refreshToken(), httpRequest.getHeader("User-Agent"));
        var o = r.outcome();
        if (r.response() != null) {
            AuthResponse resp = r.response();
            audit.log(resp.orgId(), resp.userId(), resp.email(), "TOKEN_REFRESHED", "User", resp.userId().toString(), httpRequest, null);
            return ResponseEntity.ok(resp);
        }
        if (o.status() == RefreshTokenService.Status.REUSE_DETECTED) {
            audit.log(null, o.userId(), null, "REFRESH_REUSE_DETECTED", "User",
                    o.userId() == null ? null : o.userId().toString(), httpRequest, Map.of("action", "family_revoked"));
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired session");
    }

    /** Revokes the session family of the presented refresh token. Always 204 (idempotent, no existence leak). */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody(required = false) LogoutRequest req, HttpServletRequest httpRequest) {
        var owner = authService.logout(req == null ? null : req.refreshToken());
        owner.ifPresent(uid -> audit.log(null, uid, null, "LOGOUT", "User", uid.toString(), httpRequest, null));
        return ResponseEntity.noContent().build();
    }

    /** Revokes every session of the calling user. Requires a valid access token (checked here: path is permitAll). */
    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(AuthenticatedUser me, HttpServletRequest httpRequest) {
        if (me == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        int n = authService.logoutAll(me.userId());
        audit.log(me.orgId(), me.userId(), me.email(), "LOGOUT_ALL", "User", me.userId().toString(), httpRequest,
                Map.of("sessionsRevoked", n));
        return ResponseEntity.noContent().build();
    }
}
