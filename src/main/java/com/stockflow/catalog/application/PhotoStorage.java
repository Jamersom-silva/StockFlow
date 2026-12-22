package com.stockflow.catalog.application;
import com.stockflow.catalog.domain.CatalogData.*;
import java.util.UUID;

/** Porta de arquivos privados; o cliente não controla o caminho nem a chave. */
public interface PhotoStorage {
    ImageRef save(UUID tenant, UUID product, ImageContent content);
    ImageContent read(UUID tenant, ImageRef ref);
    void remove(UUID tenant, ImageRef ref);
}
