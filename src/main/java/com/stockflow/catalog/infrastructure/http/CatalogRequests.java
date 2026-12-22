package com.stockflow.catalog.infrastructure.http;

import com.stockflow.catalog.domain.CatalogData.*;
import com.stockflow.identity.application.IdentityFailure;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import tools.jackson.databind.JsonNode;

import java.util.*;
import java.util.function.Function;

/** DTOs de criação e interpretação explícita de PATCH: campos ausentes nunca apagam valores. */
final class CatalogRequests {
    private CatalogRequests() {}
    public record CategoryCreate(@NotBlank @Size(max=160) String name) {}
    public record SupplierCreate(@NotBlank @Size(max=160) String name,@Size(min=1,max=300) String contact) {}
    public record VariantCreate(@NotBlank @Size(max=80) String sku,@Size(min=1,max=80) String barcode,
                                @NotBlank @Size(max=24) String baseUnit,@NotNull Boolean fractionalAllowed,
                                @Size(max=20) Map<@NotBlank @Size(max=80) String,@NotNull @Size(max=128) String> attributes) {
        VariantInput input() { return new VariantInput(sku,barcode,baseUnit,fractionalAllowed,attributes); }
    }
    public record ProductCreate(@NotBlank @Size(max=160) String name,@Size(max=2000) String description,UUID categoryId,
                                @NotNull Boolean stockManaged,@NotNull TrackingMode trackingMode,@NotNull @Valid VariantCreate initialVariant) {
        ProductInput input() { return new ProductInput(name,description,categoryId,stockManaged,trackingMode,initialVariant.input()); }
    }

    // Permitir null somente nos campos explicitamente removíveis. Tipos e campos extras são recusados.
    private static void fields(JsonNode body,String... allowed) {
        if(body==null || !body.isObject()) throw malformed();
        var keys=Set.of(allowed);
        for(var entry:body.properties()) if(!keys.contains(entry.getKey())) throw malformed();
    }
    private static IdentityFailure malformed() { return new IdentityFailure(400,"BAD_REQUEST","Campos ou tipos da requisição inválidos."); }
    private static <T> Change<T> change(JsonNode body,String key,boolean nullable,Function<JsonNode,T> fn) {
        var value=body.get(key);
        if(value==null) return new Change<>(false,null);
        if(value.isNull()) {
            if(!nullable) throw malformed();
            return new Change<>(true,null);
        }
        return new Change<>(true,fn.apply(value));
    }
    private static String str(JsonNode node) { if(!node.isTextual()) throw malformed();return node.asText(); }
    private static Boolean bool(JsonNode node) { if(!node.isBoolean()) throw malformed();return node.booleanValue(); }
    private static UUID uuid(JsonNode node) {
        try { return UUID.fromString(str(node)); } catch(IllegalArgumentException ex) { throw malformed(); }
    }
    private static TrackingMode tracking(JsonNode node) {
        try { return TrackingMode.valueOf(str(node)); } catch(IllegalArgumentException ex) { throw malformed(); }
    }
    private static Map<String,String> attrs(JsonNode node) {
        if(!node.isObject()) throw malformed();
        var map=new LinkedHashMap<String,String>();
        for(var entry:node.properties()) map.put(entry.getKey(),str(entry.getValue()));
        return map;
    }
    static CategoryPatch category(JsonNode body) {
        fields(body,"name","active");
        return new CategoryPatch(change(body,"name",false,CatalogRequests::str),change(body,"active",false,CatalogRequests::bool));
    }
    static SupplierPatch supplier(JsonNode body) {
        fields(body,"name","contact","active");
        return new SupplierPatch(change(body,"name",false,CatalogRequests::str),change(body,"contact",true,CatalogRequests::str),
                change(body,"active",false,CatalogRequests::bool));
    }
    static ProductPatch product(JsonNode body) {
        fields(body,"name","description","categoryId","stockManaged","trackingMode","active");
        return new ProductPatch(change(body,"name",false,CatalogRequests::str),change(body,"description",true,CatalogRequests::str),
                change(body,"categoryId",true,CatalogRequests::uuid),change(body,"stockManaged",false,CatalogRequests::bool),
                change(body,"trackingMode",false,CatalogRequests::tracking),change(body,"active",false,CatalogRequests::bool));
    }
    static VariantPatch variant(JsonNode body) {
        fields(body,"sku","barcode","baseUnit","fractionalAllowed","attributes","active");
        return new VariantPatch(change(body,"sku",false,CatalogRequests::str),change(body,"barcode",true,CatalogRequests::str),
                change(body,"baseUnit",false,CatalogRequests::str),change(body,"fractionalAllowed",false,CatalogRequests::bool),
                change(body,"attributes",false,CatalogRequests::attrs),change(body,"active",false,CatalogRequests::bool));
    }

    // Schemas usados pela documentação gerada; o parser acima preserva a diferença entre ausente e null.
    record CategoryPatchSchema(String name,Boolean active) {}
    record SupplierPatchSchema(String name,String contact,Boolean active) {}
    record ProductPatchSchema(String name,String description,UUID categoryId,Boolean stockManaged,TrackingMode trackingMode,Boolean active) {}
    record VariantPatchSchema(String sku,String barcode,String baseUnit,Boolean fractionalAllowed,Map<String,String> attributes,Boolean active) {}
}
