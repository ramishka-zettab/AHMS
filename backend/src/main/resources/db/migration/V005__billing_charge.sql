-- Charge contract (AHMS-154): every module sends what a patient must pay for into billing.charge.
-- A charge is source-linked and idempotent: one (source_module, source_id, idempotency_key) is one charge, and an
-- idempotency key is never reused for another source, so a retry or double click can never bill twice.
-- patient_id, visit_id, admission_id and price_item_id have no foreign keys yet: those tables arrive with the
-- patient, OPD/IPD and price-list modules (same approach as core.user_store_scope.location_code). invoice_id arrives
-- with invoicing (AHMS-115).

CREATE TABLE billing.charge (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    patient_id         bigint        NOT NULL,
    visit_id           bigint,
    admission_id       bigint,
    payer_type         varchar(20)   NOT NULL,
    source_module      varchar(50)   NOT NULL,
    source_id          varchar(100)  NOT NULL,
    idempotency_key    varchar(100)  NOT NULL,
    kind               varchar(20)   NOT NULL,
    description        varchar(500)  NOT NULL,
    qty                numeric(12,3) NOT NULL,
    unit_price         numeric(14,2) NOT NULL,
    amount             numeric(14,2) NOT NULL,
    price_item_id      bigint        NOT NULL,
    extra              boolean       NOT NULL DEFAULT false,
    status             varchar(20)   NOT NULL DEFAULT 'UNBILLED',
    invoice_id         bigint,
    reverses_charge_id bigint REFERENCES billing.charge (id),
    reversal_reason    text,
    created_by         varchar(100)  NOT NULL,
    created_at         timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT charge_source_key UNIQUE (source_module, source_id, idempotency_key),
    -- The same key under another source is a conflict, not a second charge: see ChargeService.emit.
    CONSTRAINT charge_idempotency_key_once UNIQUE (idempotency_key),
    CONSTRAINT charge_one_reversal_per_charge UNIQUE (reverses_charge_id),
    CONSTRAINT charge_kind CHECK (kind IN
        ('CONSULTATION', 'BED', 'MEALS', 'THERAPY', 'PHARMACY', 'SERVICE', 'PACKAGE', 'OIL')),
    CONSTRAINT charge_status CHECK (status IN ('UNBILLED', 'INVOICED', 'REVERSED')),
    CONSTRAINT charge_payer_type CHECK (payer_type IN ('PAYING', 'NON_PAYING')),
    CONSTRAINT charge_qty_positive CHECK (qty > 0),
    CONSTRAINT charge_unit_price_not_negative CHECK (unit_price >= 0),
    -- A reversal row has the same quantity and price as the original and the opposite amount.
    CONSTRAINT charge_amount CHECK (
        (reverses_charge_id IS NULL AND amount = qty * unit_price)
        OR (reverses_charge_id IS NOT NULL AND amount = -(qty * unit_price))),
    CONSTRAINT charge_reversal_has_reason CHECK (
        reverses_charge_id IS NULL OR (reversal_reason IS NOT NULL AND status = 'REVERSED')),
    CONSTRAINT charge_invoice_link CHECK ((status = 'INVOICED') = (invoice_id IS NOT NULL))
);

CREATE INDEX charge_patient_id_idx ON billing.charge (patient_id);
CREATE INDEX charge_visit_id_idx ON billing.charge (visit_id) WHERE visit_id IS NOT NULL;
CREATE INDEX charge_admission_id_idx ON billing.charge (admission_id) WHERE admission_id IS NOT NULL;
CREATE INDEX charge_unbilled_idx ON billing.charge (patient_id) WHERE status = 'UNBILLED';

-- Charges are never deleted. The only change allowed on an existing row is its billing link: UNBILLED -> INVOICED
-- (set by invoicing together with invoice_id) or UNBILLED -> REVERSED (set by ChargeService.reverse). Nothing else
-- on the row can change, and a charge that is INVOICED or REVERSED never changes again. Triggers also stop a
-- superuser; the REVOKE removes DELETE and TRUNCATE from the table owner.
CREATE FUNCTION billing.guard_charge_change() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN
        RAISE EXCEPTION 'billing.charge is append-only: % is not allowed', TG_OP;
    END IF;
    IF (to_jsonb(NEW) - 'status' - 'invoice_id') IS DISTINCT FROM (to_jsonb(OLD) - 'status' - 'invoice_id') THEN
        RAISE EXCEPTION 'billing.charge is append-only: only status and invoice_id may change';
    END IF;
    IF NOT (OLD.status = 'UNBILLED' AND NEW.status IN ('INVOICED', 'REVERSED')) THEN
        RAISE EXCEPTION 'billing.charge status may only move from UNBILLED to INVOICED or REVERSED';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER charge_guard_row
    BEFORE UPDATE OR DELETE ON billing.charge
    FOR EACH ROW EXECUTE FUNCTION billing.guard_charge_change();

CREATE TRIGGER charge_guard_truncate
    BEFORE TRUNCATE ON billing.charge
    FOR EACH STATEMENT EXECUTE FUNCTION billing.guard_charge_change();

REVOKE DELETE, TRUNCATE ON billing.charge FROM PUBLIC, CURRENT_USER;
