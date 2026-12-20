package ai.careerpilot.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public class AuthDtos {

    public record RegisterRequest(
            @NotBlank String organizationName,
            @Email @NotBlank String email,
            @NotBlank @Size(min = 8, max = 100) String password,
            @NotBlank String fullName) {}

    public record LoginRequest(@Email @NotBlank String email, @NotBlank String password) {}

    public record AuthResponse(
            String accessToken,
            String tokenType,
            long expiresInMinutes,
            UUID userId,
            UUID orgId,
            String email,
            String role,
            String fullName,
            /** Opaque rotating refresh token. Additive field; shown once, store securely. */
            String refreshToken) {}

    public record RefreshRequest(@NotBlank @Size(max = 256) String refreshToken) {}

    /** refreshToken optional so logout is always idempotent and never reveals token validity. */
    public record LogoutRequest(@Size(max = 256) String refreshToken) {}
}
