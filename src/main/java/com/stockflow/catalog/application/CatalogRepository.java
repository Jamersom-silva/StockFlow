package com.stockflow.catalog.application;

import com.stockflow.catalog.domain.CatalogData.*;
import java.util.Optional;
import java.util.UUID;

/** Porta de persistência: toda consulta de negócio recebe o tenant explicitamente. */
public interface CatalogRepository {
    boolean lockTenant(UUID tenant, boolean write);
    Optional<Category> category(UUID tenant, UUID id);
    Page<Category> categories(UUID tenant, int page, int size);
    void insertCategory(UUID tenant, Category category);
    void updateCategory(UUID tenant, Category category);
    boolean categoryNameExists(UUID tenant, String name, UUID except);
    boolean activeProductsInCategory(UUID tenant, UUID id);
    Optional<Supplier> supplier(UUID tenant, UUID id);
    Page<Supplier> suppliers(UUID tenant, int page, int size);
    void insertSupplier(UUID tenant, Supplier supplier);
    void updateSupplier(UUID tenant, Supplier supplier);
    Optional<Product> product(UUID tenant, UUID id);
    Page<Product> products(UUID tenant, String q, String sku, String barcode, int page, int size);
    void insertProduct(UUID tenant, Product product);
    void updateProduct(UUID tenant, Product product);
    Optional<Variant> variant(UUID tenant, UUID id);
    Page<Variant> variants(UUID tenant, UUID product, int page, int size);
    void insertVariant(UUID tenant, Variant variant);
    void updateVariant(UUID tenant, Variant variant);
    boolean skuExists(UUID tenant, String sku, UUID except);
    // Proteções introduzidas junto ao ledger; preservar unidade, rastreio e histórico.
    boolean productHasBatches(UUID tenant,UUID product);
    boolean productHasStockHistoryOrPolicy(UUID tenant,UUID product);
    boolean productHasPositiveStockOrPolicy(UUID tenant,UUID product);
    boolean variantHasStockHistoryOrPolicy(UUID tenant,UUID variant);
    boolean variantHasPositiveStockOrPolicy(UUID tenant,UUID variant);
    Optional<ImageRef> image(UUID tenant, UUID product);
    void putImage(UUID tenant, ImageRef image);
    void deleteImage(UUID tenant, UUID product);
    void audit(UUID tenant, UUID actor, String action, String resource, UUID id, String requestId);
}
