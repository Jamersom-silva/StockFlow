package com.stockflow.expiration.infrastructure.http;

import com.stockflow.expiration.application.ExpirationService;
import com.stockflow.expiration.domain.ExpirationData.*;
import com.stockflow.identity.domain.IdentityData.ExpirationPolicy;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.shared.domain.RequestActor;
import com.stockflow.inventory.domain.InventoryData.Page;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import java.net.URI;
import java.util.UUID;

/** Endpoints para conferência física, políticas de validade e alertas persistidos. */
@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name="bearerAuth")
public class ExpirationController {
    private final ExpirationService service;
    public ExpirationController(ExpirationService service){this.service=service;}
    private static String request(HttpServletRequest r){return String.valueOf(r.getAttribute("stockflow.requestId"));}
    @GetMapping("/products/{id}/expiration-policy")
    @Operation(summary="Consultar política efetiva de validade")
    public ExpirationPolicy policy(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id){return service.policy(actor,id);}
    @PutMapping("/products/{id}/expiration-policy")
    @Operation(summary="Configurar política de validade do produto",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=ExpirationPolicy.class))))
    public ExpirationPolicy policy(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,@RequestBody JsonNode b,HttpServletRequest r){
        return service.putPolicy(actor,id,ExpirationRequests.policy(b),request(r));
    }
    @GetMapping("/inspections")
    @Operation(summary="Consultar histórico de conferências físicas")
    public Page<Inspection> inspections(@AuthenticationPrincipal IdentityPrincipal actor,@RequestParam(required=false) UUID variantId,
            @RequestParam(required=false) UUID locationId,@RequestParam(required=false) UUID batchId,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        return service.inspections(actor,variantId,locationId,batchId,page,size);
    }
    @GetMapping("/inspections/{id}")
    @Operation(summary="Consultar conferência física")
    public Inspection inspection(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id){return service.get(actor,id);}
    @PostMapping("/inspections")
    @Operation(summary="Registrar nova conferência sem alterar saldo",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=InspectionInput.class))))
    public ResponseEntity<Inspection> create(@AuthenticationPrincipal IdentityPrincipal actor,@io.swagger.v3.oas.annotations.Parameter(required=true) @RequestHeader(value="Idempotency-Key",required=false) String key,
            @RequestBody JsonNode b,HttpServletRequest r){
        var result=service.create(actor,ExpirationRequests.uuid(key),ExpirationRequests.inspection(b),request(r));
        return ResponseEntity.created(URI.create("/api/v1/inspections/"+result.id())).body(result);
    }
    @GetMapping("/alerts")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Listar alertas; sem state, inclui abertos e reconhecidos")
    public Page<Alert> alerts(@AuthenticationPrincipal RequestActor actor,@RequestParam(required=false) State state,
            @RequestParam(required=false) UUID locationId,@RequestParam(required=false) Severity severity,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        return service.alerts(actor,state,locationId,severity,page,size);
    }
    @PostMapping("/alerts/{id}/acknowledgement")
    @Operation(summary="Reconhecer alerta sem resolver")
    public Alert acknowledge(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,HttpServletRequest r){
        return service.acknowledge(actor,id,request(r));
    }
}
