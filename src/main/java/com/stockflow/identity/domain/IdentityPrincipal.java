package com.stockflow.identity.domain;

import java.util.UUID;
import com.stockflow.shared.domain.RequestActor;

/** Identidade reconstruída do banco após verificar o JWT; nunca vem de tenant ou papel informado pelo cliente. */
public record IdentityPrincipal(UUID userId, UUID companyId, Role role, String email, long authVersion) implements RequestActor {}
