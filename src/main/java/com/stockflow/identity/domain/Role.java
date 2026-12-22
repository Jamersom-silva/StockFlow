package com.stockflow.identity.domain;

/** Papéis por associação; a mesma conta pode ter papéis diferentes em empresas distintas. */
public enum Role {
    OWNER, MANAGER, OPERATOR, VIEWER
}
