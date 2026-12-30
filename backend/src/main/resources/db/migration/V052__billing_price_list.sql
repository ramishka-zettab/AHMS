-- Price list (AHMS-86): the items that can be charged and every price they have had, each from a date. A recorded price
-- is never edited or deleted; a change is a new row. Seeds no item and no price: finance enters them.
-- Medicines are not here; their selling price is on the catalogue (AHMS-80).

CREATE TABLE billing.price_item (
    id         bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    category   varchar(20)  NOT NULL,
    name_en    varchar(200) NOT NULL,
    name_si    varchar(200),
    name_ta    varchar(200),
    created_by varchar(100) NOT NULL,
    created_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT price_item_category CHECK (category IN ('CONSULTATION', 'BED', 'SERVICE', 'THERAPY', 'PACKAGE', 'OIL')),
    CONSTRAINT price_item_name_en_not_blank CHECK (btrim(name_en) <> '')
);
CREATE UNIQUE INDEX price_item_name_key ON billing.price_item (category, lower(name_en));

CREATE TABLE billing.price_version (
    id             bigint        GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    price_item_id  bigint        NOT NULL REFERENCES billing.price_item (id),
    amount         numeric(14,2) NOT NULL,
    effective_from date          NOT NULL,
    reason         varchar(500)  NOT NULL,
    status         varchar(20)   NOT NULL,
    proposed_by    varchar(100)  NOT NULL,
    proposed_at    timestamptz   NOT NULL,
    decided_by     varchar(100),            -- null while waiting, and when no approval was needed
    decided_at     timestamptz,
    CONSTRAINT price_version_amount CHECK (amount >= 0 AND amount <> 'NaN'),
    CONSTRAINT price_version_reason_not_blank CHECK (btrim(reason) <> ''),
    CONSTRAINT price_version_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT price_version_decision CHECK ((decided_by IS NULL) = (decided_at IS NULL)
        AND (status <> 'PENDING' OR decided_by IS NULL) AND (status <> 'REJECTED' OR decided_by IS NOT NULL)),
    CONSTRAINT price_version_second_person CHECK (status <> 'APPROVED' OR decided_by IS DISTINCT FROM proposed_by)
);
CREATE UNIQUE INDEX price_version_pending_key ON billing.price_version (price_item_id) WHERE status = 'PENDING';
CREATE INDEX price_version_in_force_idx ON billing.price_version (price_item_id, effective_from);

CREATE FUNCTION billing.price_version_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN
        RAISE EXCEPTION 'recorded prices are never deleted' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status <> 'PENDING' OR (to_jsonb(NEW) - ARRAY['status', 'decided_by', 'decided_at'])
            IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'decided_by', 'decided_at']) THEN
        RAISE EXCEPTION 'a recorded price is never changed, only a waiting one decided'
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.status <> 'PENDING' AND NEW.decided_by IS NULL THEN
        RAISE EXCEPTION 'a decision names who made it' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER price_version_protect BEFORE UPDATE OR DELETE ON billing.price_version
    FOR EACH ROW EXECUTE FUNCTION billing.price_version_protect();
CREATE TRIGGER price_version_protect_truncate BEFORE TRUNCATE ON billing.price_version
    FOR EACH STATEMENT EXECUTE FUNCTION billing.price_version_protect();

REVOKE DELETE, TRUNCATE ON billing.price_version FROM PUBLIC, CURRENT_USER;
