package com.stockflow.expiration.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Observações e alertas têm identidade própria; quantidade física nunca substitui o saldo. */
public final class ExpirationData {
    private ExpirationData() {}
    public enum AlertType {EXPIRATION,LOW_STOCK}
    public enum Severity {PREVENTIVE,ATTENTION,URGENT,CRITICAL,EXPIRED}
    public enum State {OPEN,ACKNOWLEDGED,RESOLVED}
    public record InspectionInput(UUID variantId,UUID locationId,UUID batchId,String observedQuantity,String notes) {}
    public record Inspection(UUID id,UUID variantId,UUID locationId,UUID batchId,String observedQuantity,
                             Instant observedAt,UUID observedBy,boolean stockManaged,String notes) {}
    public record Alert(UUID id,AlertType type,UUID variantId,UUID locationId,UUID batchId,State state,
                        Severity severity,long episode,LocalDate expiresOn,String recordedQuantity,String observedQuantity,
                        Instant lastInspectedAt,boolean stale,Instant updatedAt) {}
    public record InspectionReplay(String requestHash,UUID inspectionId) {}
}
