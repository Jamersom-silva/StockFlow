package com.stockflow.integration.domain;

import com.stockflow.shared.domain.RequestActor;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Contratos externos: credencial versionada e identidade estável são conceitos distintos. */
public final class IntegrationData {
    private IntegrationData() {}
    public static final Set<String> SCOPES=Set.of("catalog:read","stock:read","stock:write","batch:read","alerts:read","sales:write");
    public record Principal(UUID companyId,UUID integrationId,UUID credentialId,Set<String> scopes) implements RequestActor {
        public Principal {scopes=Set.copyOf(scopes);}
    }
    public record KeyInput(String label,List<String> scopes,Instant expiresAt) {}
    public record KeyMetadata(UUID id,String label,List<String> scopes,Instant expiresAt,Instant revokedAt) {}
    public record KeyIssued(KeyMetadata metadata,String secret) {
        @Override public String toString(){return "KeyIssued[metadata="+metadata+", secret=REDACTED]";}
    }
    public record Credential(Principal principal,String digest,Instant expiresAt,Instant revokedAt,boolean active) {}
    public enum EventType { SALE,CANCELLATION,RETURN }
    public record SaleItem(String sku,UUID batchId,String quantity) {}
    public record SaleEvent(String externalEventId,EventType eventType,String originalExternalEventId,UUID locationId,List<SaleItem> items) {}
    public record SaleResult(String externalEventId,List<UUID> movementIds,Instant acceptedAt) {}
    public record Event(UUID id,String externalId,EventType type,UUID locationId,UUID originalId,String hash,Instant acceptedAt) {}
    public record EventMovement(UUID movementId,String sku) {}
}
