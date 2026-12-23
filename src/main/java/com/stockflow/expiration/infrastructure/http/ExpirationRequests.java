package com.stockflow.expiration.infrastructure.http;

import com.stockflow.expiration.domain.ExpirationData.InspectionInput;
import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.domain.IdentityData.ExpirationPolicy;
import tools.jackson.databind.JsonNode;
import java.util.Set;
import java.util.UUID;

/** JSON estrito: não aceitar número como quantidade, nem actorId, tenantId ou horário do cliente. */
final class ExpirationRequests {
    private ExpirationRequests(){}
    private static IdentityFailure malformed(){return new IdentityFailure(400,"BAD_REQUEST","Campos ou tipos da requisição inválidos.");}
    private static void fields(JsonNode body,String... allowed){
        if(body==null || !body.isObject())throw malformed();
        var keys=Set.of(allowed);for(var e:body.properties())if(!keys.contains(e.getKey()))throw malformed();
    }
    private static String text(JsonNode body,String key,boolean required,boolean nullable){
        var n=body.get(key);
        if(n==null){if(required)throw IdentityFailure.validation("Campo obrigatório ausente.");return null;}
        if(n.isNull() && nullable)return null;
        if(!n.isTextual())throw malformed();return n.asText();
    }
    static UUID uuid(String v){
        if(v==null)throw malformed();
        try{var id=UUID.fromString(v);if(!id.toString().equalsIgnoreCase(v))throw malformed();return id;}
        catch(IllegalArgumentException e){throw malformed();}
    }
    private static int number(JsonNode b,String key){
        var n=b.get(key);if(n==null)throw IdentityFailure.validation("Campo obrigatório ausente.");
        if(!n.isIntegralNumber() || !n.canConvertToInt())throw malformed();return n.intValue();
    }
    static InspectionInput inspection(JsonNode b){
        fields(b,"variantId","locationId","batchId","observedQuantity","notes");
        var batch=text(b,"batchId",false,true);
        return new InspectionInput(uuid(text(b,"variantId",true,false)),uuid(text(b,"locationId",true,false)),
                batch==null?null:uuid(batch),text(b,"observedQuantity",true,false),text(b,"notes",false,false));
    }
    static ExpirationPolicy policy(JsonNode b){
        fields(b,"preventiveDays","attentionDays","urgentDays","criticalDays","staleDays");
        return new ExpirationPolicy(number(b,"preventiveDays"),number(b,"attentionDays"),number(b,"urgentDays"),number(b,"criticalDays"),number(b,"staleDays"));
    }
}
