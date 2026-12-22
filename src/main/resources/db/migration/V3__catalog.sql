-- Catálogo: identificadores compostos impedem referências entre empresas.
CREATE TABLE categories (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    name varchar(160) NOT NULL CHECK (length(trim(name)) > 0),
    active boolean NOT NULL DEFAULT true,
    UNIQUE (tenant_id,id)
);
CREATE UNIQUE INDEX category_name_uq ON categories(tenant_id,lower(name));

CREATE TABLE suppliers (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    name varchar(160) NOT NULL CHECK (length(trim(name)) > 0),
    contact varchar(300),
    active boolean NOT NULL DEFAULT true,
    UNIQUE (tenant_id,id)
);
CREATE INDEX supplier_name_idx ON suppliers(tenant_id,lower(name),id);

CREATE TABLE products (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    name varchar(160) NOT NULL CHECK (length(trim(name)) > 0),
    description varchar(2000),
    category_id uuid,
    stock_managed boolean NOT NULL,
    tracking_mode varchar(8) NOT NULL CHECK (tracking_mode IN ('NONE','LOT','EXPIRY')),
    active boolean NOT NULL DEFAULT true,
    UNIQUE (tenant_id,id),
    FOREIGN KEY (tenant_id,category_id) REFERENCES categories(tenant_id,id)
);
CREATE INDEX product_name_idx ON products(tenant_id,lower(name),id);
CREATE INDEX product_category_idx ON products(tenant_id,category_id);

-- SKU permanece reservado mesmo se arquivado; barcode pode identificar vários candidatos.
CREATE TABLE variants (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    product_id uuid NOT NULL,
    sku varchar(80) NOT NULL CHECK (length(trim(sku)) > 0),
    barcode varchar(80),
    base_unit varchar(24) NOT NULL CHECK (length(trim(base_unit)) > 0),
    fractional_allowed boolean NOT NULL,
    attributes jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(attributes) = 'object'),
    active boolean NOT NULL DEFAULT true,
    UNIQUE (tenant_id,id),
    FOREIGN KEY (tenant_id,product_id) REFERENCES products(tenant_id,id)
);
CREATE UNIQUE INDEX variant_sku_uq ON variants(tenant_id,lower(sku));
CREATE INDEX variant_product_idx ON variants(tenant_id,product_id,lower(sku),id);
CREATE INDEX variant_barcode_idx ON variants(tenant_id,barcode);

-- Uma foto validada por produto. O arquivo privado utiliza chave gerada pelo servidor.
CREATE TABLE product_images (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    product_id uuid NOT NULL,
    object_key uuid NOT NULL UNIQUE,
    mime_type varchar(16) NOT NULL CHECK (mime_type IN ('image/jpeg','image/png')),
    size_bytes integer NOT NULL CHECK (size_bytes BETWEEN 1 AND 5242880),
    checksum varchar(64) NOT NULL CHECK (checksum ~ '^[0-9a-f]{64}$'),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id,product_id),
    FOREIGN KEY (tenant_id,product_id) REFERENCES products(tenant_id,id)
);
