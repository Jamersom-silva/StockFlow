package com.stockflow.reporting.infrastructure.http;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.reporting.application.ReportService;
import com.stockflow.reporting.domain.ReportData.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.*;

/** Anexos gerados sob autorização, sem URL pública, cache ou caminhos fornecidos pelo cliente. */
@RestController
@RequestMapping("/api/v1/reports")
@SecurityRequirement(name="bearerAuth")
@ApiResponse(responseCode="200",description="Relatório",content={
        @Content(mediaType="application/pdf",schema=@Schema(type="string",format="binary")),
        @Content(mediaType="text/csv",schema=@Schema(type="string",format="binary"))})
public class ReportController {
    private final ReportService service;
    public ReportController(ReportService service){this.service=service;}
    public record Query(@DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
                        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,UUID locationId,UUID categoryId,Format format){}
    public record InventoryQuery(UUID locationId,UUID categoryId,Format format){}
    private static void parameters(HttpServletRequest request,boolean dated){
        var keys=dated?Set.of("from","to","locationId","categoryId","format"):Set.of("locationId","categoryId","format");
        for(var entry:request.getParameterMap().entrySet())
            if(!keys.contains(entry.getKey()) || entry.getValue().length!=1 || entry.getValue()[0].isBlank())
                throw new IdentityFailure(400,"BAD_REQUEST","Parâmetros de relatório inválidos.");
    }
    private ResponseEntity<byte[]> download(IdentityPrincipal actor,Kind kind,Filter filter,Format format,HttpServletRequest request){
        parameters(request,kind.dated());
        var export=service.export(actor,kind,filter,format==null?Format.pdf:format);
        MediaType type=export.format()==Format.pdf?MediaType.APPLICATION_PDF:MediaType.parseMediaType("text/csv;charset=UTF-8");
        return ResponseEntity.ok().contentType(type).contentLength(export.bytes().length)
                .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(export.filename()).build().toString())
                .header("X-Content-Type-Options","nosniff").cacheControl(CacheControl.noStore()).body(export.bytes());
    }
    private ResponseEntity<byte[]> dated(IdentityPrincipal actor,Kind kind,Query q,HttpServletRequest r){
        return download(actor,kind,new Filter(q.from(),q.to(),q.locationId(),q.categoryId()),q.format(),r);
    }
    @GetMapping("/expirations") @Operation(summary="Exportar validades no intervalo inclusivo (PDF com fotos ou CSV)")
    public ResponseEntity<byte[]> expirations(@AuthenticationPrincipal IdentityPrincipal actor,@ParameterObject @ModelAttribute Query q,HttpServletRequest r){return dated(actor,Kind.EXPIRATIONS,q,r);}
    @GetMapping("/inventory") @Operation(summary="Exportar posições correntes de estoque")
    public ResponseEntity<byte[]> inventory(@AuthenticationPrincipal IdentityPrincipal actor,@ParameterObject @ModelAttribute InventoryQuery q,HttpServletRequest r){
        return download(actor,Kind.INVENTORY,new Filter(null,null,q.locationId(),q.categoryId()),q.format(),r);
    }
    @GetMapping("/movements") @Operation(summary="Exportar linhas do histórico de movimentos")
    public ResponseEntity<byte[]> movements(@AuthenticationPrincipal IdentityPrincipal actor,@ParameterObject @ModelAttribute Query q,HttpServletRequest r){return dated(actor,Kind.MOVEMENTS,q,r);}
    @GetMapping("/losses") @Operation(summary="Exportar descartes e reversões de descarte")
    public ResponseEntity<byte[]> losses(@AuthenticationPrincipal IdentityPrincipal actor,@ParameterObject @ModelAttribute Query q,HttpServletRequest r){return dated(actor,Kind.LOSSES,q,r);}
    @GetMapping("/inspections") @Operation(summary="Exportar histórico de conferências físicas")
    public ResponseEntity<byte[]> inspections(@AuthenticationPrincipal IdentityPrincipal actor,@ParameterObject @ModelAttribute Query q,HttpServletRequest r){return dated(actor,Kind.INSPECTIONS,q,r);}
}
