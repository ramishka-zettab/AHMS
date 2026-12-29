-- Print log (AHMS-146): one row for every export and print, append-only. Rows are inserted by PrintLogService only.
-- audit_event_id is deliberately not a foreign key: PostgreSQL checks a foreign key by locking the parent row with
-- the owner's rights, and V002 takes UPDATE on audit.audit_event away from the owner.
CREATE TABLE audit.print_log (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    audit_event_id bigint       NOT NULL UNIQUE,
    at             timestamptz  NOT NULL,
    user_id        varchar(100) NOT NULL,
    document_code  varchar(100) NOT NULL,
    output         varchar(10)  NOT NULL,
    language       varchar(2)   NOT NULL,
    from_date      date,                 -- null for a document with no period
    to_date        date,
    row_count      integer,
    CONSTRAINT print_log_document_code_not_blank CHECK (btrim(document_code) <> ''),
    CONSTRAINT print_log_output CHECK (output IN ('PDF', 'CSV', 'PRINT')),   -- PRINT: a print was asked for
    CONSTRAINT print_log_language CHECK (language IN ('en', 'si', 'ta')),
    CONSTRAINT print_log_period CHECK (from_date <= to_date),
    CONSTRAINT print_log_row_count CHECK (row_count >= 0)
);

CREATE FUNCTION audit.reject_print_log_change() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit.print_log is append-only: % is not allowed', TG_OP;
END;
$$;

CREATE TRIGGER print_log_no_update_delete
    BEFORE UPDATE OR DELETE ON audit.print_log
    FOR EACH ROW EXECUTE FUNCTION audit.reject_print_log_change();

CREATE TRIGGER print_log_no_truncate
    BEFORE TRUNCATE ON audit.print_log
    FOR EACH STATEMENT EXECUTE FUNCTION audit.reject_print_log_change();

REVOKE UPDATE, DELETE, TRUNCATE ON audit.print_log FROM PUBLIC, CURRENT_USER;
