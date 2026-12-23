-- Políticas opcionais por produto; sem configuração específica, valem os limites da empresa.
CREATE TABLE expiration_policies (
    tenant_id uuid NOT NULL,
    product_id uuid NOT NULL,
    preventive_days integer NOT NULL,
    attention_days integer NOT NULL,
    urgent_days integer NOT NULL,
    critical_days integer NOT NULL,
    stale_days integer NOT NULL,
    PRIMARY KEY (tenant_id,product_id),
    FOREIGN KEY (tenant_id,product_id) REFERENCES products(tenant_id,id),
    CHECK (preventive_days>attention_days AND attention_days>urgent_days
        AND urgent_days>critical_days AND critical_days>=0 AND stale_days>0)
);

-- Conferências são evidência imutável, sem impacto direto no saldo contábil.
CREATE TABLE inspections (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    variant_id uuid NOT NULL,
    location_id uuid NOT NULL,
    batch_id uuid,
    observed_quantity numeric(19,6) NOT NULL CHECK (observed_quantity>=0),
    observed_at timestamptz NOT NULL,
    observed_by_user_id uuid NOT NULL,
    stock_managed boolean NOT NULL,
    notes varchar(500),
    sequence_no bigint GENERATED ALWAYS AS IDENTITY,
    UNIQUE (tenant_id,id),
    UNIQUE (sequence_no),
    FOREIGN KEY (tenant_id,variant_id) REFERENCES variants(tenant_id,id),
    FOREIGN KEY (tenant_id,location_id) REFERENCES locations(tenant_id,id),
    FOREIGN KEY (tenant_id,variant_id,batch_id) REFERENCES batches(tenant_id,variant_id,id),
    FOREIGN KEY (tenant_id,observed_by_user_id) REFERENCES memberships(tenant_id,user_id)
);
CREATE INDEX inspection_latest_idx ON inspections(tenant_id,variant_id,location_id,batch_id,sequence_no DESC);
CREATE INDEX inspection_history_idx ON inspections(tenant_id,observed_at DESC,sequence_no DESC);
-- Sequência de inserção resolve empate de relógio e preserva ordem sob a trava da empresa.
CREATE VIEW latest_inspections AS
    SELECT DISTINCT ON (tenant_id,variant_id,location_id,batch_id) *
    FROM inspections ORDER BY tenant_id,variant_id,location_id,batch_id,sequence_no DESC;
REVOKE INSERT,UPDATE,DELETE ON latest_inspections FROM stockflow_app;

-- Estende a deduplicação já implantada sem apagar ou reescrever resultados de estoque.
ALTER TABLE idempotency_records DROP CONSTRAINT idempotency_records_operation_check;
ALTER TABLE idempotency_records ALTER COLUMN movement_id DROP NOT NULL;
ALTER TABLE idempotency_records ADD COLUMN inspection_id uuid,
    ADD FOREIGN KEY (tenant_id,inspection_id) REFERENCES inspections(tenant_id,id),
    ADD CHECK ((operation IN ('MOVEMENT','REVERSAL') AND movement_id IS NOT NULL AND inspection_id IS NULL)
        OR (operation='INSPECTION' AND movement_id IS NULL AND inspection_id IS NOT NULL));

-- Um episódio ativo por chave de negócio; episódios resolvidos são mantidos.
CREATE TABLE alerts (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    type varchar(16) NOT NULL CHECK (type IN ('EXPIRATION','LOW_STOCK')),
    variant_id uuid NOT NULL,
    location_id uuid NOT NULL,
    batch_id uuid,
    severity varchar(16) NOT NULL CHECK (severity IN ('PREVENTIVE','ATTENTION','URGENT','CRITICAL','EXPIRED')),
    state varchar(16) NOT NULL CHECK (state IN ('OPEN','ACKNOWLEDGED','RESOLVED')),
    episode bigint NOT NULL CHECK (episode>0),
    expires_on date,
    recorded_quantity numeric CHECK (recorded_quantity>=0),
    observed_quantity numeric(19,6) CHECK (observed_quantity>=0),
    last_inspected_at timestamptz,
    stale boolean NOT NULL,
    opened_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    acknowledged_at timestamptz,
    acknowledged_by uuid,
    resolved_at timestamptz,
    UNIQUE (tenant_id,id),
    UNIQUE NULLS NOT DISTINCT (tenant_id,type,variant_id,location_id,batch_id,episode),
    FOREIGN KEY (tenant_id,variant_id) REFERENCES variants(tenant_id,id),
    FOREIGN KEY (tenant_id,location_id) REFERENCES locations(tenant_id,id),
    FOREIGN KEY (tenant_id,variant_id,batch_id) REFERENCES batches(tenant_id,variant_id,id),
    FOREIGN KEY (tenant_id,acknowledged_by) REFERENCES memberships(tenant_id,user_id),
    CHECK ((type='EXPIRATION' AND batch_id IS NOT NULL AND expires_on IS NOT NULL)
        OR (type='LOW_STOCK' AND batch_id IS NULL AND expires_on IS NULL AND recorded_quantity IS NOT NULL)),
    CHECK ((acknowledged_at IS NULL)=(acknowledged_by IS NULL)),
    CHECK (state<>'ACKNOWLEDGED' OR acknowledged_at IS NOT NULL),
    CHECK ((state='RESOLVED')=(resolved_at IS NOT NULL))
);
CREATE UNIQUE INDEX alert_active_uq ON alerts(tenant_id,type,variant_id,location_id,batch_id) NULLS NOT DISTINCT
    WHERE state<>'RESOLVED';
CREATE INDEX alert_list_idx ON alerts(tenant_id,state,location_id,updated_at DESC,id);
REVOKE UPDATE,DELETE,TRUNCATE ON inspections FROM stockflow_app;
REVOKE DELETE,TRUNCATE ON alerts,expiration_policies FROM stockflow_app;
