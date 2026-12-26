package com.stockflow.integration.infrastructure.http;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.integration.domain.IntegrationData.*;
import tools.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.*;

/** Tipos JSON estritos: não converter números de SKU, quantidade ou IDs em texto implicitamente. */
final class IntegrationRequests {
    private IntegrationRequests(){}
    private static IdentityFailure malformed(){return new IdentityFailure(400,"BAD_REQUEST","Campos ou tipos da requisição inválidos.");}
    private static void fields(JsonNode body,String... allowed){
        if(body==null || !body.isObject())throw malformed();
        var keys=Set.of(allowed);for(var entry:body.properties())if(!keys.contains(entry.getKey()))throw malformed();
    }
    private static JsonNode field(JsonNode body,String name,boolean required,boolean nullable){
        var value=body.get(name);
        if(value==null){if(required)throw IdentityFailure.validation("Campo obrigatório ausente.");return null;}
        if(value.isNull()){if(!nullable)throw malformed();return null;}
        return value;
    }
    private static String string(JsonNode n){if(n==null)return null;if(!n.isTextual())throw malformed();return n.asText();}
    private static String text(JsonNode n,String name,boolean required,boolean nullable){return string(field(n,name,required,nullable));}
    private static UUID uuid(JsonNode n,String name,boolean required,boolean nullable){
        String s=text(n,name,required,nullable);
        if(s==null)return null;
        try{var id=UUID.fromString(s);if(!id.toString().equalsIgnoreCase(s))throw malformed();return id;}
        catch(IllegalArgumentException e){throw malformed();}
    }
    private static Instant expiry(JsonNode n){
        try{return Instant.parse(text(n,"expiresAt",true,false));}
        catch(java.time.DateTimeException e){throw malformed();}
    }
    static KeyInput key(JsonNode n){
        fields(n,"label","scopes","expiresAt");var entries=field(n,"scopes",true,false);
        if(!entries.isArray())throw malformed();
        if(entries.size()<1 || entries.size()>6)throw IdentityFailure.validation("Informe de 1 a 6 escopos.");
        var scopes=new ArrayList<String>();for(var scope:entries)scopes.add(string(scope));
        return new KeyInput(text(n,"label",true,false),scopes,expiry(n));
    }
    static Instant rotation(JsonNode n){fields(n,"expiresAt");return expiry(n);}
    static SaleEvent sale(JsonNode n){
        fields(n,"externalEventId","eventType","originalExternalEventId","locationId","items");
        EventType type;
        try{type=EventType.valueOf(text(n,"eventType",true,false));}catch(IllegalArgumentException e){throw malformed();}
        var list=field(n,"items",true,false);
        if(!list.isArray())throw malformed();
        if(list.size()<1 || list.size()>100)throw IdentityFailure.validation("Informe de 1 a 100 itens.");
        var items=new ArrayList<SaleItem>();
        for(var item:list){fields(item,"sku","quantity","batchId");items.add(new SaleItem(text(item,"sku",true,false),uuid(item,"batchId",false,true),text(item,"quantity",true,false)));}
        return new SaleEvent(text(n,"externalEventId",true,false),type,text(n,"originalExternalEventId",false,false),uuid(n,"locationId",true,false),items);
    }
}
