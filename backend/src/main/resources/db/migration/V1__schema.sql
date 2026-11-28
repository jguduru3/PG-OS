-- PG Control core schema
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- ---------- Organisation, branding, add-ons ----------
CREATE TABLE organizations (
    id              BIGSERIAL PRIMARY KEY,
    name            VARCHAR(120) NOT NULL,
    brand_name      VARCHAR(120) NOT NULL,
    language        VARCHAR(2)   NOT NULL DEFAULT 'en' CHECK (language IN ('en','te','hi')),
    logo_url        VARCHAR(500),
    brand_color     VARCHAR(7)   NOT NULL DEFAULT '#1F6FEB' CHECK (brand_color ~ '^#[0-9A-Fa-f]{6}$'),
    upi_id          VARCHAR(100),
    whatsapp_number VARCHAR(15),
    landlord_name   VARCHAR(120),
    landlord_pan    VARCHAR(10)  CHECK (landlord_pan IS NULL OR landlord_pan ~ '^[A-Z]{5}[0-9]{4}[A-Z]$'),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE org_features (
    org_id   BIGINT      NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    feature  VARCHAR(30) NOT NULL,
    enabled  BOOLEAN     NOT NULL DEFAULT TRUE,
    PRIMARY KEY (org_id, feature)
);

CREATE TABLE properties (
    id          BIGSERIAL PRIMARY KEY,
    org_id      BIGINT       NOT NULL REFERENCES organizations(id),
    name        VARCHAR(120) NOT NULL,
    address     VARCHAR(500),
    upi_id      VARCHAR(100),
    gst_number  VARCHAR(15),
    active      BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_properties_org ON properties(org_id);

-- ---------- Staff & roles ----------
CREATE TABLE staff (
    id               BIGSERIAL PRIMARY KEY,
    org_id           BIGINT       NOT NULL REFERENCES organizations(id),
    name             VARCHAR(120) NOT NULL,
    mobile           VARCHAR(15)  NOT NULL UNIQUE,
    role             VARCHAR(20)  NOT NULL CHECK (role IN ('OWNER','MANAGER','CARETAKER','COOK')),
    pin_hash         VARCHAR(100),
    active           BOOLEAN      NOT NULL DEFAULT TRUE,
    invite_token_hash VARCHAR(64) UNIQUE,
    invite_expires_at TIMESTAMPTZ,
    failed_attempts  INT          NOT NULL DEFAULT 0,
    locked_until     TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_staff_org ON staff(org_id);

CREATE TABLE staff_properties (
    staff_id    BIGINT NOT NULL REFERENCES staff(id) ON DELETE CASCADE,
    property_id BIGINT NOT NULL REFERENCES properties(id) ON DELETE CASCADE,
    PRIMARY KEY (staff_id, property_id)
);

-- ---------- Rooms & beds ----------
CREATE TABLE rooms (
    id          BIGSERIAL PRIMARY KEY,
    property_id BIGINT      NOT NULL REFERENCES properties(id),
    name        VARCHAR(30) NOT NULL,
    floor       VARCHAR(10),
    UNIQUE (property_id, name)
);

CREATE TABLE beds (
    id           BIGSERIAL PRIMARY KEY,
    room_id      BIGINT        NOT NULL REFERENCES rooms(id),
    property_id  BIGINT        NOT NULL REFERENCES properties(id),
    label        VARCHAR(10)   NOT NULL,
    monthly_rent NUMERIC(12,2) NOT NULL CHECK (monthly_rent >= 0),
    active       BOOLEAN       NOT NULL DEFAULT TRUE,
    UNIQUE (room_id, label)
);
CREATE INDEX idx_beds_property ON beds(property_id);

-- ---------- Tenants ----------
CREATE TABLE tenants (
    id                BIGSERIAL PRIMARY KEY,
    org_id            BIGINT        NOT NULL REFERENCES organizations(id),
    property_id       BIGINT        NOT NULL REFERENCES properties(id),
    bed_id            BIGINT        REFERENCES beds(id),
    name              VARCHAR(120)  NOT NULL,
    phone             VARCHAR(15)   NOT NULL,
    language          VARCHAR(2)    NOT NULL DEFAULT 'en' CHECK (language IN ('en','te','hi')),
    date_of_birth     DATE,
    move_in_date      DATE          NOT NULL,
    notice_date       DATE,
    move_out_date     DATE,
    status            VARCHAR(10)   NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','NOTICE','LEFT')),
    monthly_rent      NUMERIC(12,2) NOT NULL CHECK (monthly_rent >= 0),
    deposit_amount    NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (deposit_amount >= 0),
    deposit_refunded  BOOLEAN       NOT NULL DEFAULT FALSE,
    meals_enabled     BOOLEAN       NOT NULL DEFAULT TRUE,
    id_verified       BOOLEAN       NOT NULL DEFAULT FALSE,
    app_token_hash    VARCHAR(64)   UNIQUE,
    version           BIGINT        NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
-- one live tenant per bed: enforced in the database, safe under concurrency
CREATE UNIQUE INDEX uq_tenant_live_bed ON tenants(bed_id) WHERE status IN ('ACTIVE','NOTICE') AND bed_id IS NOT NULL;
CREATE INDEX idx_tenants_property_status ON tenants(property_id, status);
CREATE INDEX idx_tenants_org_status ON tenants(org_id, status);
CREATE INDEX idx_tenants_phone ON tenants(phone);
CREATE INDEX idx_tenants_name_trgm ON tenants USING gin (name gin_trgm_ops);
CREATE INDEX idx_tenants_dob_md ON tenants ((EXTRACT(MONTH FROM date_of_birth)), (EXTRACT(DAY FROM date_of_birth))) WHERE status <> 'LEFT';

-- ---------- Rent: invoices, payments, receipts ----------
CREATE TABLE invoices (
    id           BIGSERIAL PRIMARY KEY,
    org_id       BIGINT        NOT NULL REFERENCES organizations(id),
    property_id  BIGINT        NOT NULL REFERENCES properties(id),
    tenant_id    BIGINT        NOT NULL REFERENCES tenants(id),
    period       DATE          NOT NULL CHECK (EXTRACT(DAY FROM period) = 1),
    amount       NUMERIC(12,2) NOT NULL CHECK (amount >= 0),
    paid_amount  NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (paid_amount >= 0),
    due_date     DATE          NOT NULL,
    status       VARCHAR(25)   NOT NULL DEFAULT 'UNPAID' CHECK (status IN ('UNPAID','PARTIAL','PENDING_CONFIRMATION','PAID')),
    paid_at      TIMESTAMPTZ,
    version      BIGINT        NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, period),
    CHECK (paid_amount <= amount)
);
CREATE INDEX idx_invoices_org_period ON invoices(org_id, period);
CREATE INDEX idx_invoices_property_period ON invoices(property_id, period);
CREATE INDEX idx_invoices_open ON invoices(org_id, due_date) WHERE status <> 'PAID';

CREATE TABLE payments (
    id            BIGSERIAL PRIMARY KEY,
    org_id        BIGINT        NOT NULL REFERENCES organizations(id),
    invoice_id    BIGINT        NOT NULL REFERENCES invoices(id),
    tenant_id     BIGINT        NOT NULL REFERENCES tenants(id),
    amount        NUMERIC(12,2) NOT NULL CHECK (amount > 0),
    method        VARCHAR(10)   NOT NULL CHECK (method IN ('UPI','CASH','BANK')),
    reference     VARCHAR(60),
    status        VARCHAR(10)   NOT NULL CHECK (status IN ('CLAIMED','CONFIRMED','REJECTED')),
    recorded_by   BIGINT        REFERENCES staff(id),
    claimed_at    TIMESTAMPTZ,
    confirmed_at  TIMESTAMPTZ,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX idx_payments_invoice ON payments(invoice_id);
CREATE INDEX idx_payments_org_status ON payments(org_id, status);
CREATE INDEX idx_payments_tenant ON payments(tenant_id);
-- only one open claim per invoice
CREATE UNIQUE INDEX uq_payment_open_claim ON payments(invoice_id) WHERE status = 'CLAIMED';

-- gapless receipt numbers per organisation per financial year
CREATE TABLE receipt_sequences (
    org_id     BIGINT      NOT NULL REFERENCES organizations(id),
    fy         VARCHAR(7)  NOT NULL,           -- e.g. 2026-27
    last_value BIGINT      NOT NULL,
    PRIMARY KEY (org_id, fy)
);

CREATE TABLE receipts (
    id          BIGSERIAL PRIMARY KEY,
    org_id      BIGINT        NOT NULL REFERENCES organizations(id),
    payment_id  BIGINT        NOT NULL UNIQUE REFERENCES payments(id),
    tenant_id   BIGINT        NOT NULL REFERENCES tenants(id),
    fy          VARCHAR(7)    NOT NULL,
    seq         BIGINT        NOT NULL,
    receipt_no  VARCHAR(30)   NOT NULL,
    amount      NUMERIC(12,2) NOT NULL,
    issued_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (org_id, fy, seq),
    UNIQUE (org_id, receipt_no)
);
CREATE INDEX idx_receipts_tenant ON receipts(tenant_id, issued_at);

-- ---------- ID verification / police register ----------
CREATE TABLE id_verifications (
    id           BIGSERIAL PRIMARY KEY,
    tenant_id    BIGINT       NOT NULL UNIQUE REFERENCES tenants(id),
    id_type      VARCHAR(20)  NOT NULL CHECK (id_type IN ('AADHAAR','PASSPORT','DRIVING_LICENCE','VOTER_ID','PAN')),
    last4_enc    VARCHAR(200) NOT NULL,   -- AES-GCM, base64(iv || ciphertext)
    address      VARCHAR(500) NOT NULL,
    consent_at   TIMESTAMPTZ  NOT NULL,
    verified_by  BIGINT       NOT NULL REFERENCES staff(id),
    verified_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- ---------- Food ----------
CREATE TABLE menus (
    property_id  BIGINT       NOT NULL REFERENCES properties(id),
    day_of_week  SMALLINT     NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    breakfast    VARCHAR(300),
    lunch        VARCHAR(300),
    dinner       VARCHAR(300),
    PRIMARY KEY (property_id, day_of_week)
);

CREATE TABLE meal_skips (
    tenant_id  BIGINT      NOT NULL REFERENCES tenants(id),
    meal_date  DATE        NOT NULL,
    meal       VARCHAR(10) NOT NULL CHECK (meal IN ('BREAKFAST','LUNCH','DINNER')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, meal_date, meal)
);
CREATE INDEX idx_meal_skips_date ON meal_skips(meal_date);

CREATE TABLE food_purchases (
    id            BIGSERIAL PRIMARY KEY,
    property_id   BIGINT        NOT NULL REFERENCES properties(id),
    purchase_date DATE          NOT NULL,
    item          VARCHAR(200)  NOT NULL,
    amount        NUMERIC(12,2) NOT NULL CHECK (amount > 0),
    recorded_by   BIGINT        NOT NULL REFERENCES staff(id),
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX idx_food_purchases_prop_date ON food_purchases(property_id, purchase_date);

-- ---------- Expenses ----------
CREATE TABLE expenses (
    id           BIGSERIAL PRIMARY KEY,
    org_id       BIGINT        NOT NULL REFERENCES organizations(id),
    property_id  BIGINT        NOT NULL REFERENCES properties(id),
    category     VARCHAR(20)   NOT NULL CHECK (category IN ('LEASE','FOOD','SALARY','ELECTRICITY','WATER','INTERNET','MAINTENANCE','CLEANING','OTHER')),
    details      VARCHAR(300),
    amount       NUMERIC(12,2) NOT NULL CHECK (amount > 0),
    spent_on     DATE          NOT NULL,
    recorded_by  BIGINT        NOT NULL REFERENCES staff(id),
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX idx_expenses_org_date ON expenses(org_id, spent_on);
CREATE INDEX idx_expenses_prop_date ON expenses(property_id, spent_on);

-- ---------- Requests ----------
CREATE TABLE service_requests (
    id           BIGSERIAL PRIMARY KEY,
    org_id       BIGINT       NOT NULL REFERENCES organizations(id),
    property_id  BIGINT       NOT NULL REFERENCES properties(id),
    tenant_id    BIGINT       NOT NULL REFERENCES tenants(id),
    category     VARCHAR(15)  NOT NULL CHECK (category IN ('WATER','ELECTRICITY','WIFI','CLEANING','FOOD','OTHER')),
    description  VARCHAR(1000) NOT NULL,
    photo_path   VARCHAR(300),
    status       VARCHAR(12)  NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','IN_PROGRESS','DONE')),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_requests_org_status ON service_requests(org_id, status);
CREATE INDEX idx_requests_tenant ON service_requests(tenant_id);

CREATE TABLE request_events (
    id          BIGSERIAL PRIMARY KEY,
    request_id  BIGINT      NOT NULL REFERENCES service_requests(id),
    status      VARCHAR(12) NOT NULL,
    actor_type  VARCHAR(10) NOT NULL,
    actor_id    BIGINT      NOT NULL,
    at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_request_events_req ON request_events(request_id);

-- ---------- Wishes ----------
CREATE TABLE festivals (
    code   VARCHAR(20)  NOT NULL,
    name   VARCHAR(60)  NOT NULL,
    on_date DATE        NOT NULL,
    PRIMARY KEY (code, on_date)
);

CREATE TABLE org_festivals (
    org_id   BIGINT      NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    code     VARCHAR(20) NOT NULL,
    enabled  BOOLEAN     NOT NULL DEFAULT TRUE,
    PRIMARY KEY (org_id, code)
);

-- ---------- Partner offers (opt-in only) ----------
CREATE TABLE offers (
    id        BIGSERIAL PRIMARY KEY,
    title     VARCHAR(200) NOT NULL,
    category  VARCHAR(30)  NOT NULL,
    details   VARCHAR(1000),
    active    BOOLEAN      NOT NULL DEFAULT TRUE
);
CREATE TABLE offer_consents (
    org_id       BIGINT      NOT NULL REFERENCES organizations(id),
    offer_id     BIGINT      NOT NULL REFERENCES offers(id),
    consented_by BIGINT      NOT NULL REFERENCES staff(id),
    consented_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (org_id, offer_id)
);

-- ---------- Audit log: append-only ----------
CREATE TABLE audit_log (
    id          BIGSERIAL PRIMARY KEY,
    org_id      BIGINT       NOT NULL,
    actor_type  VARCHAR(10)  NOT NULL,
    actor_id    BIGINT,
    action      VARCHAR(50)  NOT NULL,
    entity      VARCHAR(40)  NOT NULL,
    entity_id   BIGINT,
    details     TEXT,
    at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_audit_org_at ON audit_log(org_id, at DESC);

CREATE OR REPLACE FUNCTION audit_log_immutable() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_audit_no_update BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_immutable();
CREATE TRIGGER trg_audit_no_truncate BEFORE TRUNCATE ON audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION audit_log_immutable();
