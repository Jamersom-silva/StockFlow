package com.stockflow.identity.infrastructure.http;

import com.stockflow.identity.application.IdentityService;
import com.stockflow.identity.application.OpaqueTokens;
import com.stockflow.identity.domain.IdentityData.*;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.identity.infrastructure.security.AuthRateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.UUID;

/** Adaptador HTTP. Nenhum controller consulta banco diretamente; autorização e transação estão no caso de uso. */
@RestController
@RequestMapping("/api/v1")
public class IdentityController {
    private final IdentityService service;
    private final AuthRateLimiter limiter;
    public IdentityController(IdentityService service,AuthRateLimiter limiter){this.service=service;this.limiter=limiter;}

    private static String requestId(HttpServletRequest request) {
        return String.valueOf(request.getAttribute("stockflow.requestId"));
    }

    @PostMapping("/auth/login")
    @Operation(summary="Autenticar usuário")
    public ResponseEntity<Tokens> login(@Valid @RequestBody IdentityRequests.Login body,HttpServletRequest request) {
        // Além da quota por IP do filtro, limitar a conta sem armazenar e-mail em claro na tabela de quotas.
        limiter.check("account:"+OpaqueTokens.digest(IdentityService.normalizeEmail(body.email())),10);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.login(body.email(),body.password(),body.companyId(),requestId(request)));
    }

    @PostMapping("/auth/refresh")
    @Operation(summary="Rotacionar refresh token")
    public ResponseEntity<Tokens> refresh(@Valid @RequestBody IdentityRequests.Refresh body,HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.refresh(body.refreshToken(),requestId(request)));
    }

    @PostMapping("/auth/logout")
    @Operation(summary="Revogar família de refresh tokens")
    public ResponseEntity<Void> logout(@Valid @RequestBody IdentityRequests.Refresh body,HttpServletRequest request) {
        service.logout(body.refreshToken(),requestId(request));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/auth/invitations/accept")
    @Operation(summary="Aceitar convite de uso único")
    public ResponseEntity<Void> accept(@Valid @RequestBody IdentityRequests.InviteAccept body,HttpServletRequest request) {
        service.acceptInvitation(body.inviteToken(),body.password(),requestId(request));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    @Operation(summary="Identidade vigente",security=@SecurityRequirement(name="bearerAuth"))
    public Me me(@AuthenticationPrincipal IdentityPrincipal actor) { return new Me(actor.userId(),actor.companyId(),actor.role(),actor.email()); }
    public record Me(UUID userId,UUID companyId,com.stockflow.identity.domain.Role role,String email) {}

    @GetMapping("/company")
    @Operation(summary="Consultar empresa selecionada",security=@SecurityRequirement(name="bearerAuth"))
    public Company company(@AuthenticationPrincipal IdentityPrincipal actor) { return service.company(actor); }

    @PatchMapping("/company")
    @Operation(summary="Alterar empresa selecionada",security=@SecurityRequirement(name="bearerAuth"))
    public Company patchCompany(@AuthenticationPrincipal IdentityPrincipal actor,@Valid @RequestBody IdentityRequests.CompanyPatch body,HttpServletRequest request) {
        var policy=body.defaultExpirationPolicy()==null?null:body.defaultExpirationPolicy().domain();
        return service.patchCompany(actor,body.name(),body.timeZone(),policy,body.stockAlertEnabled(),requestId(request));
    }

    @GetMapping("/memberships")
    @Operation(summary="Listar membros da empresa",security=@SecurityRequirement(name="bearerAuth"))
    public Page<Membership> memberships(@AuthenticationPrincipal IdentityPrincipal actor,
                                        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return service.memberships(actor,page,size);
    }

    @PostMapping("/memberships")
    @Operation(summary="Emitir convite de associação",security=@SecurityRequirement(name="bearerAuth"))
    public ResponseEntity<InviteIssued> invite(@AuthenticationPrincipal IdentityPrincipal actor,@Valid @RequestBody IdentityRequests.Invite body,HttpServletRequest request) {
        // O token aparece somente na resposta de criação, nunca em listagens/auditoria.
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore())
                .body(service.invite(actor,body.email(),body.role(),requestId(request)));
    }

    @PatchMapping("/memberships/{userId}")
    @Operation(summary="Alterar papel ou status de associação",security=@SecurityRequirement(name="bearerAuth"))
    public Membership patchMember(@AuthenticationPrincipal IdentityPrincipal actor,@PathVariable UUID userId,
                                  @Valid @RequestBody IdentityRequests.MembershipPatch body,HttpServletRequest request) {
        return service.patchMembership(actor,userId,body.role(),body.active(),requestId(request));
    }

    @GetMapping("/audit-events")
    @Operation(summary="Auditoria da empresa selecionada",security=@SecurityRequirement(name="bearerAuth"))
    public Page<AuditEvent> audit(@AuthenticationPrincipal IdentityPrincipal actor,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required=false) @Size(max=160) String action) {
        return service.audits(actor,page,size,from,to,action);
    }
}
