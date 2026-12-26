package com.stockflow.inventory.infrastructure.http;

import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.shared.domain.RequestActor;
import com.stockflow.inventory.application.InventoryService;
import com.stockflow.inventory.domain.InventoryData.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** API de estoque: o principal autenticado determina empresa, e o servidor determina horário e saldo. */
@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name="bearerAuth")
public class InventoryController {
    private final InventoryService service;
    public InventoryController(InventoryService service) {this.service=service;}
    private static String request(HttpServletRequest r) {return String.valueOf(r.getAttribute("stockflow.requestId"));}
    private static <T> ResponseEntity<T> created(String route,T body) {return ResponseEntity.created(URI.create("/api/v1"+route)).body(body);}

    @GetMapping("/locations")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Listar locais de armazenamento")
    public Page<Location> locations(@AuthenticationPrincipal RequestActor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return service.locations(actor,page,size);
    }
    @PostMapping("/locations")
    @Operation(summary="Cadastrar local",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=InventoryRequests.LocationCreate.class))))
    public ResponseEntity<Location> location(@AuthenticationPrincipal IdentityPrincipal actor,@RequestBody JsonNode body,HttpServletRequest r) {
        var result=service.createLocation(actor,InventoryRequests.location(body),request(r));return created("/locations/"+result.id(),result);
    }
    @PatchMapping("/locations/{id}")
    @Operation(summary="Editar ou arquivar local",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=LocationPatch.class))))
    public Location location(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,@RequestBody JsonNode body,HttpServletRequest r) {
        return service.patchLocation(actor,id,InventoryRequests.patchLocation(body),request(r));
    }

    @GetMapping("/batches")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Listar lotes por variante e validade")
    public Page<Batch> batches(@AuthenticationPrincipal RequestActor actor,@RequestParam(required=false) UUID variantId,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate expiresFrom,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate expiresTo,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return service.batches(actor,variantId,expiresFrom,expiresTo,page,size);
    }
    @PostMapping("/batches")
    @Operation(summary="Cadastrar lote sem alterar saldo",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=BatchInput.class))))
    public ResponseEntity<Batch> batch(@AuthenticationPrincipal IdentityPrincipal actor,@RequestBody JsonNode body,HttpServletRequest r) {
        var result=service.createBatch(actor,InventoryRequests.batch(body),request(r));return created("/batches/"+result.id(),result);
    }
    @GetMapping("/batches/{id}")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Consultar lote")
    public Batch batch(@AuthenticationPrincipal RequestActor actor,@PathVariable UUID id) {return service.batch(actor,id);}

    @GetMapping("/inventory")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Consultar posições de estoque e saldos exatos")
    public Page<StockPosition> inventory(@AuthenticationPrincipal RequestActor actor,@RequestParam(required=false) UUID variantId,
            @RequestParam(required=false) UUID locationId,@RequestParam(required=false) UUID batchId,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return service.inventory(actor,variantId,locationId,batchId,page,size);
    }
    @GetMapping("/variants/{id}/minimum-stock/{locationId}")
    @Operation(summary="Consultar estoque mínimo local")
    public MinimumStock minimum(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,@PathVariable UUID locationId) {
        return service.minimum(actor,id,locationId);
    }
    @PutMapping("/variants/{id}/minimum-stock/{locationId}")
    @Operation(summary="Configurar estoque mínimo local",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=MinimumStock.class))))
    public MinimumStock minimum(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,@PathVariable UUID locationId,
            @RequestBody JsonNode body,HttpServletRequest r) {
        return service.putMinimum(actor,id,locationId,InventoryRequests.minimum(body),request(r));
    }

    // Não há PUT ou DELETE de histórico; a correção é sempre um novo movimento compensatório.
    @GetMapping("/movements")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Consultar histórico de movimentações")
    public Page<Movement> movements(@AuthenticationPrincipal RequestActor actor,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return service.movements(actor,from,to,page,size);
    }
    @GetMapping("/movements/{id}")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Consultar movimentação e linhas")
    public Movement movement(@AuthenticationPrincipal RequestActor actor,@PathVariable UUID id) {return service.movement(actor,id);}
    @PostMapping("/movements")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Registrar movimentação atômica",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=InventoryRequests.ManualMovement.class))))
    public ResponseEntity<Movement> movement(@AuthenticationPrincipal RequestActor actor,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode body,HttpServletRequest r) {
        var result=service.createMovement(actor,InventoryRequests.uuid(key),InventoryRequests.movement(body),request(r));
        return created("/movements/"+result.id(),result);
    }
    @PostMapping("/movements/{id}/reversals")
    @Operation(summary="Registrar reversão total ou parcial",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=ReversalInput.class))))
    public ResponseEntity<Movement> reversal(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode body,HttpServletRequest r) {
        var result=service.reverse(actor,id,InventoryRequests.uuid(key),InventoryRequests.reversal(body),request(r));
        return created("/movements/"+result.id(),result);
    }
}
