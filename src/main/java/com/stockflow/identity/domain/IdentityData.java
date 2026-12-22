package com.stockflow.identity.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tipos do domínio e resultados das operações. Nenhuma entidade HTTP expõe credenciais persistidas. */
public final class IdentityData {
    private IdentityData() {}

    public record Account(UUID id, String email, String passwordHash, boolean active) {}
    public record Membership(UUID userId, String email, Role role, boolean active) {}
    public record ExpirationPolicy(int preventiveDays, int attentionDays, int urgentDays, int criticalDays, int staleDays) {
        public boolean valid() {
            return preventiveDays > attentionDays && attentionDays > urgentDays &&
                    urgentDays > criticalDays && criticalDays >= 0 && staleDays > 0;
        }
        public static ExpirationPolicy defaults() { return new ExpirationPolicy(30, 15, 7, 1, 7); }
    }
    public record Company(UUID id, String name, String timeZone, ExpirationPolicy defaultExpirationPolicy,
                          boolean stockAlertEnabled, boolean active) {}
    public record Invitation(UUID id, UUID companyId, String email, Role role, Instant expiresAt, Instant usedAt, UUID createdBy) {}
    public record Session(UUID id, UUID companyId, UUID userId, UUID familyId, Instant expiresAt, Instant revokedAt, Instant rotatedAt) {}
    public record InviteIssued(UUID id, String email, Role role, Instant expiresAt, String inviteToken) {}
    public record Tokens(String accessToken, String refreshToken, String tokenType, long expiresIn) {}
    public record AuditEvent(UUID id, String actorType, UUID actorId, String action, String resourceType,
                             UUID resourceId, String requestId, Instant occurredAt, Map<String,Object> metadata) {}
    public record Page<T>(List<T> items, int page, int size, long totalElements) {}
}
