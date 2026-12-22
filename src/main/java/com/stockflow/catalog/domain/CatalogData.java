package com.stockflow.catalog.domain;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tipos independentes de Spring e SQL; SKU representa variante, não lote ou produto. */
public final class CatalogData {
    private CatalogData() {}
    public enum TrackingMode { NONE, LOT, EXPIRY }
    public record Category(UUID id, String name, boolean active) {}
    public record Supplier(UUID id, String name, String contact, boolean active) {}
    public record Variant(UUID id, UUID productId, String sku, String barcode, String baseUnit,
                          boolean fractionalAllowed, Map<String,String> attributes, boolean active) {}
    public record Product(UUID id, String name, String description, UUID categoryId, boolean stockManaged,
                          TrackingMode trackingMode, boolean active, boolean imageAvailable, List<Variant> variants) {}
    public record Page<T>(List<T> items, int page, int size, long totalElements) {}
    public record VariantInput(String sku, String barcode, String baseUnit, boolean fractionalAllowed,
                               Map<String,String> attributes) {}
    public record ProductInput(String name, String description, UUID categoryId, boolean stockManaged,
                               TrackingMode trackingMode, VariantInput initialVariant) {}

    // PATCH distingue campo ausente de null explícito (ex.: remover o código de barras).
    public record Change<T>(boolean present, T value) {
        public T or(T old) { return present ? value : old; }
    }
    public record CategoryPatch(Change<String> name, Change<Boolean> active) {}
    public record SupplierPatch(Change<String> name, Change<String> contact, Change<Boolean> active) {}
    public record ProductPatch(Change<String> name, Change<String> description, Change<UUID> categoryId,
                               Change<Boolean> stockManaged, Change<TrackingMode> trackingMode, Change<Boolean> active) {}
    public record VariantPatch(Change<String> sku, Change<String> barcode, Change<String> baseUnit,
                               Change<Boolean> fractionalAllowed, Change<Map<String,String>> attributes, Change<Boolean> active) {}
    public record ImageRef(UUID id, UUID productId, UUID objectKey, String mimeType, int sizeBytes, String checksum) {}
    public record ImageContent(String mimeType, byte[] bytes) {}
}
