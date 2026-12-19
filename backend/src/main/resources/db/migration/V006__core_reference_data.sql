-- Reference data: lookup lists for dropdowns (AHMS-152). Lists are created by migrations (a developer adds a list
-- when a form needs one); admins add, rename, reorder and deactivate the items. The seed is R__core_reference_data.sql.

CREATE TABLE core.ref_list (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    list_key    varchar(50)  NOT NULL UNIQUE,
    name        varchar(200) NOT NULL,
    description text,
    source      varchar(200),                 -- the screen or plan section the list came from
    created_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ref_list_key_format CHECK (list_key ~ '^[a-z][a-z0-9_]*$')
);

-- list_key + '/' + code goes into audit.audit_event.entity_id (varchar(100)), hence 50 and 49 characters.
-- Other tables store the item code, not the id, so a code is permanent: it cannot change and the row cannot be
-- deleted (see the trigger below). To stop using an item, set active = false.
-- Sinhala and Tamil labels may be empty until the hospital's language reviewer supplies them (Q7); readers fall
-- back to the English label.
CREATE TABLE core.ref_item (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    list_id    bigint       NOT NULL REFERENCES core.ref_list (id),
    code       varchar(49)  NOT NULL,
    label_en   varchar(200) NOT NULL,
    label_si   varchar(200),
    label_ta   varchar(200),
    sort_order integer      NOT NULL DEFAULT 0,
    active     boolean      NOT NULL DEFAULT true,
    created_at timestamptz  NOT NULL DEFAULT now(),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ref_item_code_format CHECK (code ~ '^[A-Z0-9][A-Z0-9_]*$'),
    CONSTRAINT ref_item_label_en_not_blank CHECK (btrim(label_en) <> ''),
    CONSTRAINT ref_item_label_si_not_blank CHECK (label_si IS NULL OR btrim(label_si) <> ''),
    CONSTRAINT ref_item_label_ta_not_blank CHECK (label_ta IS NULL OR btrim(label_ta) <> ''),
    CONSTRAINT ref_item_list_code UNIQUE (list_id, code)
);

CREATE FUNCTION core.ref_item_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'ref_item rows cannot be deleted; set active = false' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.code <> OLD.code OR NEW.list_id <> OLD.list_id THEN
        RAISE EXCEPTION 'ref_item code and list cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER ref_item_protect BEFORE UPDATE OR DELETE ON core.ref_item
    FOR EACH ROW EXECUTE FUNCTION core.ref_item_protect();
