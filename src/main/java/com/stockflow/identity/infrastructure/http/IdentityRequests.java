package com.stockflow.identity.infrastructure.http;

import com.stockflow.identity.domain.IdentityData.ExpirationPolicy;
import com.stockflow.identity.domain.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;

/** DTOs de entrada: apenas campos do contrato; tenant e ator não são aceitos nas ações autenticadas. */
public final class IdentityRequests {
    private IdentityRequests() {}
    public record Login(@NotBlank @Email @Size(max=254) String email,
                        @NotBlank @Size(max=1024) String password,@NotNull UUID companyId) {}
    public record Refresh(@NotBlank @Size(max=128) String refreshToken) {}
    public record Invite(@NotBlank @Email @Size(max=254) String email,@NotNull Role role) {}
    public record InviteAccept(@NotBlank @Size(max=128) String inviteToken,
                               @NotBlank @Size(max=1024) String password) {}
    public record MembershipPatch(Role role,Boolean active) {}
    public record Policy(@NotNull @Min(0) Integer preventiveDays,@NotNull @Min(0) Integer attentionDays,
                         @NotNull @Min(0) Integer urgentDays,@NotNull @Min(0) Integer criticalDays,
                         @NotNull @Min(1) Integer staleDays) {
        ExpirationPolicy domain() { return new ExpirationPolicy(preventiveDays,attentionDays,urgentDays,criticalDays,staleDays); }
    }
    public record CompanyPatch(@Size(min=1,max=160) String name,@Size(min=1,max=80) String timeZone,
                               @Valid Policy defaultExpirationPolicy,Boolean stockAlertEnabled) {}
}
