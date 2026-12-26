package com.stockflow.integration.infrastructure.http;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.integration.application.ApiKeyService;
import com.stockflow.integration.application.SaleEventService;
import com.stockflow.integration.domain.IntegrationData.*;
import com.stockflow.inventory.domain.InventoryData.Page;
import com.stockflow.shared.domain.RequestActor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

/** Administra credenciais e recebe eventos externos apenas por rotas expressamente autorizadas. */
@RestController
@RequestMapping("/api/v1")
public class IntegrationController {
    private final ApiKeyService keys;
    private final SaleEventService events;
    public IntegrationController(ApiKeyService keys,SaleEventService events){this.keys=keys;this.events=events;}
    private static String request(HttpServletRequest r){return String.valueOf(r.getAttribute("stockflow.requestId"));}
    private static UUID retry(String value){
        try{if(value==null || !value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))throw new IllegalArgumentException();return UUID.fromString(value);}
        catch(IllegalArgumentException e){throw IdentityFailure.validation("Idempotency-Key UUID obrigatório.");}
    }
    public record Rotation(Instant expiresAt) {}
    @PostMapping("/api-keys")
    @Operation(summary="Emitir API key; segredo exibido uma vez",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=KeyInput.class))),security=@SecurityRequirement(name="bearerAuth"))
    public ResponseEntity<KeyIssued> create(@AuthenticationPrincipal IdentityPrincipal actor,@RequestBody JsonNode body,HttpServletRequest r){
        var key=keys.create(actor,IntegrationRequests.key(body),request(r));
        return ResponseEntity.created(URI.create("/api/v1/api-keys/"+key.metadata().id())).cacheControl(CacheControl.noStore()).body(key);
    }
    @GetMapping("/api-keys")
    @Operation(summary="Listar metadados sem segredos",security=@SecurityRequirement(name="bearerAuth"))
    public Page<KeyMetadata> list(@AuthenticationPrincipal IdentityPrincipal actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        return keys.list(actor,page,size);
    }
    @GetMapping("/api-keys/{id}")
    @Operation(summary="Consultar metadados de uma integração",security=@SecurityRequirement(name="bearerAuth"))
    public KeyMetadata get(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id){return keys.get(actor,id);}
    @DeleteMapping("/api-keys/{id}")
    @Operation(summary="Revogar integração",security=@SecurityRequirement(name="bearerAuth"))
    public ResponseEntity<Void> revoke(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,HttpServletRequest r){
        keys.revoke(actor,id,request(r));return ResponseEntity.noContent().build();
    }
    @PostMapping("/api-keys/{id}/rotation")
    @Operation(summary="Rotacionar segredo sem perder identidade externa",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=Rotation.class))),security=@SecurityRequirement(name="bearerAuth"))
    public ResponseEntity<KeyIssued> rotate(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,@RequestBody JsonNode body,HttpServletRequest r){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(keys.rotate(actor,id,IntegrationRequests.rotation(body),request(r)));
    }
    @PostMapping("/integrations/sales")
    @Operation(summary="Registrar venda, cancelamento ou devolução confirmada",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=SaleEvent.class))),security=@SecurityRequirement(name="apiKey"))
    public ResponseEntity<SaleResult> sale(@AuthenticationPrincipal Principal actor,@RequestHeader(value="Idempotency-Key",required=false) String key,
            @RequestBody JsonNode body,HttpServletRequest r){
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(events.accept(actor,retry(key),IntegrationRequests.sale(body),request(r)));
    }
    @GetMapping("/integrations/sales")
    @Operation(summary="Consultar evento externo aceito para reconciliação",security={@SecurityRequirement(name="apiKey"),@SecurityRequirement(name="bearerAuth")})
    public ResponseEntity<SaleResult> getSale(@AuthenticationPrincipal RequestActor actor,@RequestParam String externalEventId,
            @RequestParam(required=false) UUID integrationId){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(events.get(actor,integrationId,externalEventId));
    }
}
