package com.stockflow.integration.application;

import com.stockflow.integration.domain.IntegrationData.*;
import com.stockflow.inventory.domain.InventoryData.Page;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Porta de persistência das chaves e dos eventos, sempre com escopo explícito. */
public interface IntegrationRepository {
    Optional<Credential> credential(UUID id);
    Optional<KeyMetadata> key(UUID tenant,UUID id);
    Page<KeyMetadata> keys(UUID tenant,int page,int size);
    void insertKey(UUID tenant,UUID user,UUID id,String label,List<String> scopes);
    void insertCredential(UUID tenant,UUID id,UUID credential,String digest,Instant now,Instant expires);
    void revokeCurrent(UUID tenant,UUID id,Instant now);
    void disable(UUID tenant,UUID id);
    void audit(UUID tenant,UUID actor,boolean integration,String action,String resource,UUID id,String requestId);
    Optional<Event> event(UUID tenant,UUID integration,String externalId);
    Optional<Event> retry(UUID tenant,UUID integration,UUID retry);
    List<EventMovement> movements(UUID tenant,UUID integration,UUID event);
    void insertEvent(UUID tenant,UUID integration,Event event,List<EventMovement> movements);
    void saveRetry(UUID tenant,UUID integration,UUID retry,UUID event);
}
