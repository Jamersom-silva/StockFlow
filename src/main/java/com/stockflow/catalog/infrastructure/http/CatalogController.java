package com.stockflow.catalog.infrastructure.http;

import com.stockflow.catalog.application.CatalogService;
import com.stockflow.catalog.domain.CatalogData.*;
import com.stockflow.catalog.infrastructure.image.ImageCodec;
import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.shared.domain.RequestActor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/** Adaptador REST; tenant vem somente do principal, nunca do corpo ou da URL. */
@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name="bearerAuth")
public class CatalogController {
    private final CatalogService catalog;
    private final ImageCodec codec;
    private final Semaphore uploadSlot=new Semaphore(1);
    public CatalogController(CatalogService catalog,ImageCodec codec) {this.catalog=catalog;this.codec=codec;}
    private static String request(HttpServletRequest r) {return String.valueOf(r.getAttribute("stockflow.requestId"));}
    private static <T> ResponseEntity<T> created(String path,T body) {return ResponseEntity.created(URI.create("/api/v1"+path)).body(body);}

    // Categorias e fornecedores são cadastros de apoio independentes do saldo.
    @GetMapping("/categories")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Listar categorias")
    public Page<Category> categories(@AuthenticationPrincipal RequestActor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return catalog.categories(actor,page,size);
    }
    @PostMapping("/categories")
    @Operation(summary="Cadastrar categoria")
    public ResponseEntity<Category> category(@AuthenticationPrincipal IdentityPrincipal actor,@Valid @RequestBody CatalogRequests.CategoryCreate body,HttpServletRequest r) {
        var result=catalog.createCategory(actor,body.name(),request(r));return created("/categories/"+result.id(),result);
    }
    @PatchMapping("/categories/{id}")
    @Operation(summary="Alterar ou arquivar categoria",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=CatalogRequests.CategoryPatchSchema.class))))
    public Category category(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,@RequestBody JsonNode body,HttpServletRequest r) {
        return catalog.patchCategory(actor,id,CatalogRequests.category(body),request(r));
    }
    @GetMapping("/suppliers")
    @Operation(summary="Listar fornecedores")
    public Page<Supplier> suppliers(@AuthenticationPrincipal IdentityPrincipal actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return catalog.suppliers(actor,page,size);
    }
    @PostMapping("/suppliers")
    @Operation(summary="Cadastrar fornecedor")
    public ResponseEntity<Supplier> supplier(@AuthenticationPrincipal IdentityPrincipal actor,@Valid @RequestBody CatalogRequests.SupplierCreate body,HttpServletRequest r) {
        var result=catalog.createSupplier(actor,body.name(),body.contact(),request(r));return created("/suppliers/"+result.id(),result);
    }
    @PatchMapping("/suppliers/{id}")
    @Operation(summary="Alterar ou arquivar fornecedor",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=CatalogRequests.SupplierPatchSchema.class))))
    public Supplier supplier(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,@RequestBody JsonNode body,HttpServletRequest r) {
        return catalog.patchSupplier(actor,id,CatalogRequests.supplier(body),request(r));
    }

    // Busca paginada e criação transacional de produto com sua variante inicial.
    @GetMapping("/products")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Pesquisar produtos por nome, SKU ou código de barras")
    public Page<Product> products(@AuthenticationPrincipal RequestActor actor,
            @RequestParam(required=false) String q,@RequestParam(required=false) String sku,@RequestParam(required=false) String barcode,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return catalog.products(actor,q,sku,barcode,page,size);
    }
    @PostMapping("/products")
    @Operation(summary="Cadastrar produto e variante inicial")
    public ResponseEntity<Product> product(@AuthenticationPrincipal IdentityPrincipal actor,@Valid @RequestBody CatalogRequests.ProductCreate body,HttpServletRequest r) {
        var result=catalog.createProduct(actor,body.input(),request(r));return created("/products/"+result.id(),result);
    }
    @GetMapping("/products/{id}")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Consultar produto")
    public Product product(@AuthenticationPrincipal RequestActor actor,@PathVariable UUID id) {return catalog.product(actor,id);}
    @PatchMapping("/products/{id}")
    @Operation(summary="Alterar ou arquivar produto",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=CatalogRequests.ProductPatchSchema.class))))
    public Product product(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,@RequestBody JsonNode body,HttpServletRequest r) {
        return catalog.patchProduct(actor,id,CatalogRequests.product(body),request(r));
    }
    @GetMapping("/products/{id}/variants")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Listar variantes do produto")
    public Page<Variant> variants(@AuthenticationPrincipal RequestActor actor,@PathVariable UUID id,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return catalog.variants(actor,id,page,size);
    }
    @PostMapping("/products/{id}/variants")
    @Operation(summary="Cadastrar variante")
    public ResponseEntity<Variant> variant(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,@Valid @RequestBody CatalogRequests.VariantCreate body,HttpServletRequest r) {
        var result=catalog.createVariant(actor,id,body.input(),request(r));return created("/variants/"+result.id(),result);
    }
    @GetMapping("/variants/{id}")
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Consultar variante")
    public Variant variant(@AuthenticationPrincipal RequestActor actor,@PathVariable UUID id) {return catalog.variant(actor,id);}
    @PatchMapping("/variants/{id}")
    @Operation(summary="Alterar ou arquivar variante",requestBody=@io.swagger.v3.oas.annotations.parameters.RequestBody(content=@Content(schema=@Schema(implementation=CatalogRequests.VariantPatchSchema.class))))
    public Variant variant(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,@RequestBody JsonNode body,HttpServletRequest r) {
        return catalog.patchVariant(actor,id,CatalogRequests.variant(body),request(r));
    }

    // Upload aceita uma única parte. Nenhum nome original ou URL do cliente é usado no filesystem.
    @PutMapping(value="/products/{id}/image",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary="Enviar ou substituir foto privada")
    public ResponseEntity<Void> upload(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,
            @RequestParam("file") MultipartFile file,MultipartHttpServletRequest r) throws IOException {
        if(r.getMultiFileMap().size()!=1 || r.getFiles("file").size()!=1 || !r.getParameterMap().isEmpty())
            throw new IdentityFailure(400,"BAD_REQUEST","Envie somente a parte file.");
        if(file.getSize()>ImageCodec.MAX_BYTES) throw new IdentityFailure(413,"PAYLOAD_TOO_LARGE","Imagem excede 5 MiB.");
        // Autoriza o recurso antes do processamento; a transação de escrita revalida após decodificar.
        catalog.product(actor,id);
        if(!uploadSlot.tryAcquire()) throw new IdentityFailure(429,"RATE_LIMITED","Processamento de imagem ocupado. Tente novamente.");
        try(var stream=file.getInputStream()) {
            catalog.putImage(actor,id,codec.sanitize(stream),request(r));
            return ResponseEntity.noContent().build();
        } finally {uploadSlot.release();}
    }
    @GetMapping(value="/products/{id}/image",produces={"image/jpeg","image/png"})
    @Operation(security={@SecurityRequirement(name="bearerAuth"),@SecurityRequirement(name="apiKey")},summary="Obter foto privada")
    public ResponseEntity<byte[]> image(@AuthenticationPrincipal RequestActor actor,@PathVariable UUID id) {
        var image=catalog.image(actor,id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.mimeType())).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options","nosniff").body(image.bytes());
    }
    @DeleteMapping("/products/{id}/image")
    @Operation(summary="Remover foto privada")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID id,HttpServletRequest r) {
        catalog.deleteImage(actor,id,request(r));return ResponseEntity.noContent().build();
    }
}
