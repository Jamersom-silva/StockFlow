package com.stockflow.inventory.application;

import com.stockflow.inventory.domain.InventoryData.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** A porta nunca consulta identificador de negócio sem o escopo da empresa. */
public interface InventoryRepository {
    Optional<String> lockTenant(UUID tenant,boolean write);
    Optional<Location> location(UUID t,UUID id);
    Page<Location> locations(UUID t,int page,int size);
    void insertLocation(UUID t,Location location);
    void updateLocation(UUID t,Location location);
    boolean locationNameExists(UUID t,String name,UUID except);
    long activeLocations(UUID t);
    boolean locationInUse(UUID t,UUID id);
    Optional<Item> item(UUID t,UUID variant);
    Optional<UUID> variantBySku(UUID t,String sku);
    Optional<Boolean> supplierActive(UUID t,UUID supplier);
    Optional<Batch> batch(UUID t,UUID id);
    Page<Batch> batches(UUID t,UUID variant,LocalDate from,LocalDate to,int page,int size);
    boolean lotExists(UUID t,UUID variant,String code);
    void insertBatch(UUID t,Batch batch);
    Optional<Position> position(UUID t,UUID id);
    Position ensurePosition(UUID t,UUID variant,UUID location,UUID batch,Instant now);
    List<Position> fefo(UUID t,UUID variant,UUID location,LocalDate today);
    Page<StockPosition> inventory(UUID t,UUID variant,UUID location,UUID batch,int page,int size);
    void updatePosition(UUID t,Position before,BigDecimal after,Instant now);
    Optional<Movement> movement(UUID t,UUID id);
    Page<Movement> movements(UUID t,Instant from,Instant to,int page,int size);
    void insertMovement(UUID t,UUID actor,Movement movement);
    void insertIntegrationMovement(UUID t,UUID actor,Movement movement);
    boolean integrationOwnsSale(UUID t,UUID actor,UUID movementId);
    BigDecimal reversedQuantity(UUID t,UUID original,UUID position);
    Optional<Idempotency> idempotency(UUID t,UUID actor,String operation,UUID key);
    void saveIdempotency(UUID t,UUID actor,String operation,UUID key,String hash,UUID movementId);
    Optional<Idempotency> integrationIdempotency(UUID t,UUID integration,UUID key);
    void saveIntegrationIdempotency(UUID t,UUID integration,UUID key,String hash,UUID movementId);
    BigDecimal minimum(UUID t,UUID variant,UUID location);
    void putMinimum(UUID t,UUID variant,UUID location,BigDecimal value);
    void audit(UUID t,UUID actor,String action,String resource,UUID id,String requestId);
    void auditIntegration(UUID t,UUID actor,String action,String resource,UUID id,String requestId);
}
