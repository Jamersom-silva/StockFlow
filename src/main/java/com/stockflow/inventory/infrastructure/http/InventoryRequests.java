package com.stockflow.inventory.infrastructure.http;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.inventory.domain.InventoryData.*;
import tools.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.*;

/** Parser allowlist: quantidade precisa ser string JSON, sem coerção de número, boolean ou objeto. */
final class InventoryRequests {
    private InventoryRequests() {}
    private static IdentityFailure malformed() {return new IdentityFailure(400,"BAD_REQUEST","Campos ou tipos da requisição inválidos.");}
    private static void fields(JsonNode body,String... allowed) {
        if(body==null || !body.isObject()) throw malformed();
        var keys=Set.of(allowed);for(var entry:body.properties()) if(!keys.contains(entry.getKey())) throw malformed();
    }
    private static JsonNode field(JsonNode body,String field,boolean required,boolean nullable) {
        var node=body.get(field);
        if(node==null) {
            if(required) throw IdentityFailure.validation("Campo obrigatório ausente.");
            return null;
        }
        if(node.isNull()) {
            if(!nullable) throw malformed();
            return null;
        }
        return node;
    }
    private static String text(JsonNode node) {
        if(node==null)return null;if(!node.isTextual())throw malformed();return node.asText();
    }
    private static String text(JsonNode body,String field,boolean required) {return text(field(body,field,required,false));}
    static UUID uuid(String value) {
        if(value==null)throw malformed();
        try {UUID id=UUID.fromString(value);if(!id.toString().equalsIgnoreCase(value))throw malformed();return id;}
        catch(IllegalArgumentException ex){throw malformed();}
    }
    private static UUID id(JsonNode body,String key,boolean required,boolean nullable) {
        String value=text(field(body,key,required,nullable));return value==null?null:uuid(value);
    }
    private static LocalDate date(JsonNode body,String key) {
        String value=text(field(body,key,false,true));if(value==null)return null;
        try {if(!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw malformed();return LocalDate.parse(value);}
        catch(java.time.DateTimeException ex){throw malformed();}
    }
    private static <E extends Enum<E>> E value(JsonNode body,String key,Class<E> type,boolean required) {
        String value=text(body,key,required);if(value==null)return null;
        try{return Enum.valueOf(type,value);}catch(IllegalArgumentException ex){throw malformed();}
    }
    static String location(JsonNode body) {fields(body,"name");return text(body,"name",true);}
    static LocationPatch patchLocation(JsonNode body) {
        fields(body,"name","active");var active=field(body,"active",false,false);
        if(active!=null && !active.isBoolean())throw malformed();
        return new LocationPatch(text(body,"name",false),active==null?null:active.booleanValue());
    }
    static BatchInput batch(JsonNode body) {
        fields(body,"variantId","lotCode","supplierId","manufacturedOn","expiresOn");
        return new BatchInput(id(body,"variantId",true,false),text(body,"lotCode",true),id(body,"supplierId",false,true),date(body,"manufacturedOn"),date(body,"expiresOn"));
    }
    static MovementInput movement(JsonNode body) {
        fields(body,"type","variantId","locationId","batchId","destinationLocationId","quantity","adjustmentDirection","reason");
        return new MovementInput(value(body,"type",MovementType.class,true),id(body,"variantId",true,false),id(body,"locationId",true,false),
                id(body,"batchId",false,true),id(body,"destinationLocationId",false,false),text(body,"quantity",true),
                value(body,"adjustmentDirection",Direction.class,false),text(body,"reason",true));
    }
    static ReversalInput reversal(JsonNode body) {
        fields(body,"reason","lines");var list=field(body,"lines",true,false);
        if(!list.isArray())throw malformed();
        if(list.size()<1 || list.size()>100)throw IdentityFailure.validation("Informe de 1 a 100 linhas para reversão.");
        var lines=new ArrayList<ReversalLine>();
        for(var line:list) {
            fields(line,"positionId","quantity");
            lines.add(new ReversalLine(id(line,"positionId",true,false),text(line,"quantity",true)));
        }
        return new ReversalInput(text(body,"reason",true),List.copyOf(lines));
    }
    static String minimum(JsonNode body) {fields(body,"minimumQuantity");return text(body,"minimumQuantity",true);}
    // Schemas explícitos para o Swagger; a validação de tipos/condições está no parser e serviço.
    record LocationCreate(String name) {}
    enum ManualType {IN,OUT,ADJUST,TRANSFER,DISCARD}
    record ManualMovement(ManualType type,UUID variantId,UUID locationId,UUID batchId,UUID destinationLocationId,String quantity,Direction adjustmentDirection,String reason) {}
}
