package com.stockflow.expiration.application;

import com.stockflow.expiration.domain.ExpirationData.*;
import com.stockflow.identity.domain.IdentityData.ExpirationPolicy;
import com.stockflow.inventory.domain.InventoryData.Page;
import com.stockflow.catalog.domain.CatalogData.TrackingMode;
import java.time.Instant;
import java.util.*;

/** Porta de persistência: identificadores de negócio sempre acompanhados da empresa. */
public interface ExpirationRepository {
    record ProductConfig(TrackingMode mode,boolean active,ExpirationPolicy policy) {}
    Optional<ProductConfig> product(UUID tenant,UUID product);
    void putPolicy(UUID tenant,UUID product,ExpirationPolicy policy);
    Optional<Inspection> inspection(UUID tenant,UUID id);
    Page<Inspection> inspections(UUID tenant,UUID variant,UUID location,UUID batch,int page,int size);
    void insertInspection(UUID tenant,Inspection inspection);
    Optional<InspectionReplay> replay(UUID tenant,UUID actor,UUID key);
    void saveReplay(UUID tenant,UUID actor,UUID key,String hash,UUID inspection);
    Page<Alert> alerts(UUID tenant,State state,UUID location,Severity severity,int page,int size);
    Optional<Alert> alert(UUID tenant,UUID id);
    void acknowledge(UUID tenant,UUID id,UUID actor,Instant now);
    void reconcile(UUID tenant,UUID variant,Instant now);
    List<UUID> activeTenantsAfter(UUID after,int limit);
}
