package com.stockflow.shared.domain;

import java.util.UUID;

/** Identidade autenticada: pessoa ou integração, nunca convertida artificialmente em usuário. */
public interface RequestActor {
    UUID companyId();
}
