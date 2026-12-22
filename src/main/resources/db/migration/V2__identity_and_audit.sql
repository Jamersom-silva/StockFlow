-- Empresas e usuários globais; associação com chave composta por tenant.
CREATE TABLE tenants (
    id uuid PRIMARY KEY,
    name varchar(160) NOT NULL CHECK (length(trim(name)) > 0),
    time_zone varchar(80) NOT NULL,
    stock_alert_enabled boolean NOT NULL DEFAULT true,
    preventive_days integer NOT NULL DEFAULT 30,
    attention_days integer NOT NULL DEFAULT 15,
    urgent_days integer NOT NULL DEFAULT 7,
    critical_days integer NOT NULL DEFAULT 1,
    stale_days integer NOT NULL DEFAULT 7 CHECK (stale_days > 0),
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (preventive_days > attention_days AND attention_days > urgent_days
        AND urgent_days > critical_days AND critical_days >= 0)
);

CREATE TABLE user_accounts (
    id uuid PRIMARY KEY,
    email_normalized varchar(254) NOT NULL UNIQUE,
    password_hash varchar(255) NOT NULL,
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (email_normalized = lower(email_normalized))
);

CREATE TABLE memberships (
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    user_id uuid NOT NULL REFERENCES user_accounts(id),
    role varchar(16) NOT NULL CHECK (role IN ('OWNER','MANAGER','OPERATOR','VIEWER')),
    active boolean NOT NULL DEFAULT true,
    auth_version bigint NOT NULL DEFAULT 0 CHECK (auth_version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, user_id)
);
CREATE INDEX memberships_user_idx ON memberships(user_id, tenant_id);

-- Convites e sessões armazenam apenas SHA-256 de segredos aleatórios.
CREATE TABLE membership_invitations (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    email_normalized varchar(254) NOT NULL,
    role varchar(16) NOT NULL CHECK (role IN ('OWNER','MANAGER','OPERATOR','VIEWER')),
    token_hash varchar(64) NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL,
    used_at timestamptz,
    created_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, created_by_user_id) REFERENCES memberships(tenant_id, user_id)
);
CREATE INDEX invitations_tenant_idx ON membership_invitations(tenant_id, email_normalized);

CREATE TABLE refresh_sessions (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    user_id uuid NOT NULL,
    token_hash varchar(64) NOT NULL UNIQUE,
    family_id uuid NOT NULL,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    rotated_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, user_id) REFERENCES memberships(tenant_id, user_id)
);
CREATE INDEX refresh_family_idx ON refresh_sessions(tenant_id, family_id);
CREATE INDEX refresh_member_idx ON refresh_sessions(tenant_id, user_id);

-- A trilha não recebe tokens, senhas, payloads de autenticação ou hashes.
CREATE TABLE audit_events (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    actor_type varchar(16) NOT NULL CHECK (actor_type IN ('USER','INTEGRATION','SYSTEM')),
    actor_id uuid,
    action varchar(160) NOT NULL,
    resource_type varchar(160) NOT NULL,
    resource_id uuid,
    request_id varchar(160) NOT NULL,
    occurred_at timestamptz NOT NULL,
    metadata jsonb NOT NULL DEFAULT '{}'::jsonb
);
CREATE INDEX audit_tenant_time_idx ON audit_events(tenant_id, occurred_at DESC, id DESC);

-- Papel operacional pode adicionar e consultar auditoria, mas não editar, apagar ou truncar registros.
REVOKE UPDATE, DELETE, TRUNCATE ON TABLE audit_events FROM stockflow_app;
