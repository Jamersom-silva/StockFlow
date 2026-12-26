-- Identidade estável da integração e segredo versionado, sem armazenar a chave em texto.
CREATE TABLE api_keys (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    label varchar(100) NOT NULL CHECK (length(trim(label))>0),
    scopes text[] NOT NULL CHECK (cardinality(scopes) BETWEEN 1 AND 6 AND scopes <@ ARRAY['catalog:read','stock:read','stock:write','batch:read','alerts:read','sales:write']::text[] AND array_position(scopes,NULL) IS NULL),
    active boolean NOT NULL DEFAULT true,
    created_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id,id),
    FOREIGN KEY (tenant_id,created_by_user_id) REFERENCES memberships(tenant_id,user_id)
);
CREATE TABLE api_key_credentials (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    api_key_id uuid NOT NULL,
    version integer NOT NULL CHECK (version>0),
    secret_hash varchar(64) NOT NULL CHECK (secret_hash ~ '^[0-9a-f]{64}$'),
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    UNIQUE (tenant_id,api_key_id,version),
    FOREIGN KEY (tenant_id,api_key_id) REFERENCES api_keys(tenant_id,id),
    CHECK (expires_at>created_at),
    CHECK (revoked_at IS NULL OR revoked_at>=created_at)
);
CREATE UNIQUE INDEX api_key_one_current ON api_key_credentials(tenant_id,api_key_id) WHERE revoked_at IS NULL;
CREATE INDEX api_key_credentials_history ON api_key_credentials(tenant_id,api_key_id,version DESC);

-- Ledger continua append-only; FK condicional distingue pessoas de integrações.
ALTER TABLE movements DROP CONSTRAINT movements_actor_type_check, DROP CONSTRAINT movements_tenant_id_actor_id_fkey;
ALTER TABLE movements ADD CHECK (actor_type IN ('USER','INTEGRATION')),
    ADD COLUMN actor_user_id uuid GENERATED ALWAYS AS (CASE WHEN actor_type='USER' THEN actor_id END) STORED,
    ADD COLUMN actor_integration_id uuid GENERATED ALWAYS AS (CASE WHEN actor_type='INTEGRATION' THEN actor_id END) STORED,
    ADD FOREIGN KEY (tenant_id,actor_user_id) REFERENCES memberships(tenant_id,user_id),
    ADD FOREIGN KEY (tenant_id,actor_integration_id) REFERENCES api_keys(tenant_id,id),
    ADD UNIQUE (tenant_id,actor_integration_id,id);

-- Eventos aceitos e os movimentos associados são imutáveis; retry por chave ou por ID externo.
CREATE TABLE external_events (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    integration_id uuid NOT NULL,
    external_id varchar(128) NOT NULL CHECK (length(trim(external_id))>0),
    event_type varchar(16) NOT NULL CHECK (event_type IN ('SALE','CANCELLATION','RETURN')),
    location_id uuid NOT NULL,
    original_id uuid,
    request_hash varchar(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    accepted_at timestamptz NOT NULL,
    UNIQUE (tenant_id,integration_id,id),
    UNIQUE (tenant_id,integration_id,external_id),
    FOREIGN KEY (tenant_id,integration_id) REFERENCES api_keys(tenant_id,id),
    FOREIGN KEY (tenant_id,location_id) REFERENCES locations(tenant_id,id),
    FOREIGN KEY (tenant_id,integration_id,original_id) REFERENCES external_events(tenant_id,integration_id,id),
    CHECK ((event_type='SALE')=(original_id IS NULL)),
    CHECK (original_id IS DISTINCT FROM id)
);
CREATE TABLE external_event_movements (
    tenant_id uuid NOT NULL,
    integration_id uuid NOT NULL,
    event_id uuid NOT NULL,
    line_no smallint NOT NULL CHECK (line_no BETWEEN 1 AND 10000),
    movement_id uuid NOT NULL,
    sku varchar(80) NOT NULL,
    PRIMARY KEY (tenant_id,integration_id,event_id,line_no),
    UNIQUE (tenant_id,movement_id),
    FOREIGN KEY (tenant_id,integration_id,event_id) REFERENCES external_events(tenant_id,integration_id,id),
    FOREIGN KEY (tenant_id,integration_id,movement_id) REFERENCES movements(tenant_id,actor_integration_id,id)
);
CREATE TABLE external_event_retries (
    tenant_id uuid NOT NULL,
    integration_id uuid NOT NULL,
    idempotency_key uuid NOT NULL,
    event_id uuid NOT NULL,
    PRIMARY KEY (tenant_id,integration_id,idempotency_key),
    FOREIGN KEY (tenant_id,integration_id,event_id) REFERENCES external_events(tenant_id,integration_id,id)
);
CREATE TABLE integration_movement_requests (
    tenant_id uuid NOT NULL,
    integration_id uuid NOT NULL,
    idempotency_key uuid NOT NULL,
    request_hash varchar(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    movement_id uuid NOT NULL,
    PRIMARY KEY (tenant_id,integration_id,idempotency_key),
    FOREIGN KEY (tenant_id,integration_id) REFERENCES api_keys(tenant_id,id),
    FOREIGN KEY (tenant_id,integration_id,movement_id) REFERENCES movements(tenant_id,actor_integration_id,id)
);

REVOKE UPDATE, DELETE, TRUNCATE ON TABLE api_keys,api_key_credentials FROM stockflow_app;
GRANT UPDATE (active) ON api_keys TO stockflow_app;
GRANT UPDATE (revoked_at) ON api_key_credentials TO stockflow_app;
REVOKE UPDATE, DELETE, TRUNCATE ON TABLE external_events,external_event_movements,external_event_retries,integration_movement_requests FROM stockflow_app;
