package ai.careerpilot.domain;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

/**
 * One row per issued refresh token. Rows sharing a {@code familyId} form one login session's
 * rotation chain. Only the SHA-256 hash of the token is stored. Schema: V1 + V95.
 *
 * <p>State: ACTIVE = not revoked, not rotated, not expired. ROTATED = {@code rotatedAt != null}
 * (superseded by {@code replacedById}). REVOKED = {@code revoked == true}.
 */
@Entity
@Table(name = "refresh_tokens")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class RefreshToken {
    @Id @GeneratedValue
    private UUID id;

    @Column(name = "user_id", nullable = false) private UUID userId;
    @Column(name = "token_hash", nullable = false, unique = true) private String tokenHash;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(nullable = false) private boolean revoked;

    @CreationTimestamp @Column(name = "created_at", updatable = false) private Instant createdAt;

    @Column(name = "family_id", nullable = false, updatable = false) private UUID familyId;
    @Column(name = "parent_id") private UUID parentId;
    @Column(name = "rotated_at") private Instant rotatedAt;
    @Column(name = "replaced_by_id") private UUID replacedById;
    @Column(name = "revoked_at") private Instant revokedAt;
    @Column(name = "revoked_reason", length = 32) private String revokedReason;
    @Column(name = "last_used_at") private Instant lastUsedAt;
    @Column(name = "device_label", length = 100) private String deviceLabel;
    @Column(name = "user_agent", length = 255) private String userAgent;
}
