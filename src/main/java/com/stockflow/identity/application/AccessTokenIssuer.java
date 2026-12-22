package com.stockflow.identity.application;

import com.stockflow.identity.domain.IdentityPrincipal;

/** Porta de emissão de JWT; a regra de negócio desconhece a biblioteca de assinatura. */
public interface AccessTokenIssuer {
    String issue(IdentityPrincipal principal);
    long expiresInSeconds();
}
