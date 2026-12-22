-- Locais, lotes e posições pertencem à mesma empresa; FKs compostas protegem as relações.
CREATE TABLE locations (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    name varchar(160) NOT NULL CHECK (length(trim(name)) > 0),
    active boolean NOT NULL DEFAULT true,
    UNIQUE (tenant_id,id)
);
CREATE UNIQUE INDEX location_name_uq ON locations(tenant_id,lower(name));

-- Instalações existentes recebem um local inicial; novas empresas também o recebem na mesma transação.
INSERT INTO locations(id,tenant_id,name) SELECT gen_random_uuid(),id,'Principal' FROM tenants;
CREATE FUNCTION stockflow.create_default_stock_location() RETURNS trigger
LANGUAGE plpgsql SET search_path=pg_catalog,stockflow AS $$
BEGIN
    INSERT INTO stockflow.locations(id,tenant_id,name) VALUES (gen_random_uuid(),NEW.id,'Principal');
    RETURN NEW;
END;
$$;
CREATE TRIGGER tenant_default_stock_location AFTER INSERT ON tenants
FOR EACH ROW EXECUTE FUNCTION stockflow.create_default_stock_location();

CREATE TABLE batches (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    variant_id uuid NOT NULL,
    lot_code varchar(100) NOT NULL CHECK (length(trim(lot_code)) > 0),
    supplier_id uuid,
    manufactured_on date,
    expires_on date,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id,id),
    UNIQUE (tenant_id,variant_id,id),
    FOREIGN KEY (tenant_id,variant_id) REFERENCES variants(tenant_id,id),
    FOREIGN KEY (tenant_id,supplier_id) REFERENCES suppliers(tenant_id,id),
    CHECK (manufactured_on IS NULL OR expires_on IS NULL OR expires_on>=manufactured_on)
);
CREATE UNIQUE INDEX batch_code_uq ON batches(tenant_id,variant_id,lower(lot_code));
CREATE INDEX batch_expiration_idx ON batches(tenant_id,expires_on,created_at,id);
CREATE INDEX batch_supplier_idx ON batches(tenant_id,supplier_id);

-- NULLS NOT DISTINCT impede duplicação de posição sem lote.
CREATE TABLE stock_positions (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    variant_id uuid NOT NULL,
    location_id uuid NOT NULL,
    batch_id uuid,
    quantity numeric(19,6) NOT NULL DEFAULT 0 CHECK (quantity>=0),
    version bigint NOT NULL DEFAULT 0 CHECK (version>=0),
    updated_at timestamptz NOT NULL,
    UNIQUE (tenant_id,id),
    UNIQUE NULLS NOT DISTINCT (tenant_id,variant_id,location_id,batch_id),
    FOREIGN KEY (tenant_id,variant_id) REFERENCES variants(tenant_id,id),
    FOREIGN KEY (tenant_id,location_id) REFERENCES locations(tenant_id,id),
    FOREIGN KEY (tenant_id,variant_id,batch_id) REFERENCES batches(tenant_id,variant_id,id)
);
CREATE INDEX stock_location_idx ON stock_positions(tenant_id,location_id,variant_id,id);
CREATE INDEX stock_batch_idx ON stock_positions(tenant_id,batch_id) WHERE batch_id IS NOT NULL;

-- Ledger imutável de movimentações. Apenas operações JWT USER nesta etapa.
CREATE TABLE movements (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    type varchar(16) NOT NULL CHECK (type IN ('IN','OUT','ADJUST','TRANSFER','DISCARD','REVERSAL')),
    reason varchar(500) NOT NULL CHECK (length(trim(reason))>0),
    occurred_at timestamptz NOT NULL,
    actor_type varchar(16) NOT NULL DEFAULT 'USER' CHECK (actor_type='USER'),
    actor_id uuid NOT NULL,
    reverses_movement_id uuid,
    UNIQUE (tenant_id,id),
    FOREIGN KEY (tenant_id,actor_id) REFERENCES memberships(tenant_id,user_id),
    FOREIGN KEY (tenant_id,reverses_movement_id) REFERENCES movements(tenant_id,id),
    CHECK ((type='REVERSAL')=(reverses_movement_id IS NOT NULL)),
    CHECK (reverses_movement_id IS DISTINCT FROM id)
);
CREATE INDEX movements_time_idx ON movements(tenant_id,occurred_at DESC,id DESC);
CREATE INDEX movements_reverses_idx ON movements(tenant_id,reverses_movement_id) WHERE reverses_movement_id IS NOT NULL;

CREATE TABLE movement_lines (
    tenant_id uuid NOT NULL,
    movement_id uuid NOT NULL,
    line_no smallint NOT NULL CHECK (line_no BETWEEN 1 AND 100),
    position_id uuid NOT NULL,
    delta numeric(19,6) NOT NULL CHECK (delta<>0),
    quantity_before numeric(19,6) NOT NULL CHECK (quantity_before>=0),
    quantity_after numeric(19,6) NOT NULL CHECK (quantity_after>=0),
    allocation varchar(20) NOT NULL CHECK (allocation IN ('EXPLICIT','FEFO_ASSUMED','NOT_APPLICABLE')),
    PRIMARY KEY (tenant_id,movement_id,line_no),
    UNIQUE (tenant_id,movement_id,position_id),
    FOREIGN KEY (tenant_id,movement_id) REFERENCES movements(tenant_id,id),
    FOREIGN KEY (tenant_id,position_id) REFERENCES stock_positions(tenant_id,id),
    CHECK (quantity_before+delta=quantity_after)
);
CREATE INDEX movement_lines_position_idx ON movement_lines(tenant_id,position_id);

-- Idempotência manual: resultado preservado junto ao movimento, inclusive após reinício.
CREATE TABLE idempotency_records (
    tenant_id uuid NOT NULL,
    principal_type varchar(16) NOT NULL CHECK (principal_type='USER'),
    principal_id uuid NOT NULL,
    operation varchar(16) NOT NULL CHECK (operation IN ('MOVEMENT','REVERSAL')),
    idempotency_key uuid NOT NULL,
    request_hash varchar(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    response_status smallint NOT NULL CHECK (response_status=201),
    movement_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id,principal_type,principal_id,operation,idempotency_key),
    FOREIGN KEY (tenant_id,principal_id) REFERENCES memberships(tenant_id,user_id),
    FOREIGN KEY (tenant_id,movement_id) REFERENCES movements(tenant_id,id)
);

CREATE TABLE minimum_stock_policies (
    tenant_id uuid NOT NULL,
    variant_id uuid NOT NULL,
    location_id uuid NOT NULL,
    minimum_quantity numeric(19,6) NOT NULL CHECK (minimum_quantity>=0),
    PRIMARY KEY (tenant_id,variant_id,location_id),
    FOREIGN KEY (tenant_id,variant_id) REFERENCES variants(tenant_id,id),
    FOREIGN KEY (tenant_id,location_id) REFERENCES locations(tenant_id,id)
);

-- Mesmo a credencial de runtime não pode reescrever ou apagar o histórico.
REVOKE UPDATE, DELETE, TRUNCATE ON TABLE movements,movement_lines,idempotency_records,batches FROM stockflow_app;
REVOKE DELETE, TRUNCATE ON TABLE stock_positions,locations,minimum_stock_policies FROM stockflow_app;
