-- Number sequence service (AHMS-149): one row per document type with its format and counter. Numbers are issued
-- by NumberSequenceService in a short transaction of its own (a separate small connection pool), so a number is never handed out twice, even when the
-- transaction of the caller rolls back (a gap is possible, a repeat is not). Seed: R__core_number_sequence.sql.

CREATE TABLE core.number_sequence (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    doc_type   varchar(40)  NOT NULL UNIQUE,
    name       varchar(200) NOT NULL,
    format     varchar(60)  NOT NULL,       -- tokens {YYYY}, {NNN...} (3 to 12 N) and {DEVICE}; see NumberFormat
    reset      varchar(10)  NOT NULL,
    last_value bigint       NOT NULL DEFAULT 0,
    last_reset date,                         -- first day of the period of the last issued number; null when reset is NEVER
    source     varchar(200),
    created_at timestamptz  NOT NULL DEFAULT now(),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT number_sequence_doc_type_format CHECK (doc_type ~ '^[A-Z][A-Z0-9_]*$'),
    CONSTRAINT number_sequence_reset CHECK (reset IN ('NEVER', 'YEARLY', 'DAILY')),
    CONSTRAINT number_sequence_format_has_counter CHECK (format ~ '\{N{3,12}\}'),
    CONSTRAINT number_sequence_last_value CHECK (last_value >= 0),
    CONSTRAINT number_sequence_never_has_no_period CHECK (reset <> 'NEVER' OR last_reset IS NULL)
);

-- A counter only goes up inside a period and the period only moves forward, so a number can never be issued twice
-- (not by a bug, not by hand). A row is never deleted and its type and reset rule never change.
CREATE FUNCTION core.number_sequence_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'number_sequence rows cannot be deleted' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.doc_type <> OLD.doc_type OR NEW.reset <> OLD.reset THEN
        RAISE EXCEPTION 'number_sequence doc_type and reset cannot change' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.last_value < OLD.last_value
       AND NOT (OLD.last_reset IS NOT NULL AND NEW.last_reset IS NOT NULL AND NEW.last_reset > OLD.last_reset) THEN
        RAISE EXCEPTION 'number_sequence counter cannot go back inside a period' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.last_reset IS NOT NULL AND OLD.last_reset IS NOT NULL AND NEW.last_reset < OLD.last_reset THEN
        RAISE EXCEPTION 'number_sequence period cannot go back' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER number_sequence_protect BEFORE UPDATE OR DELETE ON core.number_sequence
    FOR EACH ROW EXECUTE FUNCTION core.number_sequence_protect();
