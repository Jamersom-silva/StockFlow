package com.stockflow.inventory.domain;

import com.stockflow.catalog.domain.CatalogData.TrackingMode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Tipos do estoque. Quantidades internas são decimais exatas; respostas REST usam strings. */
public final class InventoryData {
    private InventoryData() {}
    public enum MovementType { IN, OUT, ADJUST, TRANSFER, DISCARD, REVERSAL }
    public enum Direction { INCREASE, DECREASE }
    public enum Allocation { EXPLICIT, FEFO_ASSUMED, NOT_APPLICABLE }
    public record Location(UUID id,String name,boolean active) {}
    public record LocationPatch(String name,Boolean active) {}
    public record Batch(UUID id,UUID variantId,String lotCode,UUID supplierId,LocalDate manufacturedOn,LocalDate expiresOn) {}
    public record BatchInput(UUID variantId,String lotCode,UUID supplierId,LocalDate manufacturedOn,LocalDate expiresOn) {}
    public record Item(UUID id,boolean variantActive,boolean productActive,boolean stockManaged,TrackingMode trackingMode,boolean fractionalAllowed) {}
    public record Position(UUID id,UUID variantId,UUID locationId,UUID batchId,BigDecimal quantity,long version,Instant updatedAt) {}
    public record StockPosition(UUID id,UUID variantId,UUID locationId,UUID batchId,String quantity,Instant updatedAt) {}
    public record MovementInput(MovementType type,UUID variantId,UUID locationId,UUID batchId,UUID destinationLocationId,
                                String quantity,Direction adjustmentDirection,String reason) {}
    public record ReversalLine(UUID positionId,String quantity) {}
    public record ReversalInput(String reason,List<ReversalLine> lines) {}
    public record MovementLine(UUID positionId,String delta,String quantityBefore,String quantityAfter,Allocation allocation) {}
    public record Movement(UUID id,MovementType type,Instant occurredAt,String reason,List<MovementLine> lines,UUID reversesMovementId) {}
    public record MinimumStock(String minimumQuantity) {}
    public record Page<T>(List<T> items,int page,int size,long totalElements) {}
    public record Idempotency(String requestHash,UUID movementId) {}
}
