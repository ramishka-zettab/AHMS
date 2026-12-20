-- Patient schema (AHMS-46): one permanent patient record per person, with contact, emergency contacts, allergies,
-- consents and documents. The database holds the rules it can hold: the PID is unique and never changes, nothing is
-- ever deleted (records stop being used through a status), and fixed values are checked.
-- V008 (ward assignment) and V009 (device registry) are taken on dev, so this script is V010.
--
-- Lookup codes (title_code, sex_code, referred_by_code, city_code, relationship_code, allergy_type_code,
-- severity_code) hold the item code of a core.ref_list and have no foreign key, because the item key is
-- (list_id, code). Lists used: title, gender, referral_source, city, relationship, allergy_type, allergy_severity.
-- The mobile column is digits only. Its length and pattern are a setting (AHMS-144) checked by the registration API
-- (AHMS-49); the required fields of decision Q9 are also enforced there, because quick registration may skip some.

CREATE TABLE patient.patient (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    pid                  varchar(20)  NOT NULL,
    title_code           varchar(49),
    first_name           varchar(200) NOT NULL,
    last_name            varchar(200),
    sex_code             varchar(49)  NOT NULL,
    date_of_birth        date         NOT NULL,
    dob_estimated        boolean      NOT NULL DEFAULT false,
    nic                  varchar(20),
    preferred_language   varchar(2)   NOT NULL,
    patient_type_default varchar(20)  NOT NULL,
    allergy_status       varchar(20)  NOT NULL DEFAULT 'NOT_RECORDED',
    referred_by_code     varchar(49),
    quick_registered     boolean      NOT NULL DEFAULT false,
    status               varchar(20)  NOT NULL DEFAULT 'ACTIVE',
    lock_version         bigint       NOT NULL DEFAULT 0,
    created_at           timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT patient_pid_key UNIQUE (pid),
    CONSTRAINT patient_first_name CHECK (btrim(first_name) <> ''),
    CONSTRAINT patient_last_name CHECK (last_name IS NULL OR btrim(last_name) <> ''),
    CONSTRAINT patient_preferred_language CHECK (preferred_language IN ('EN', 'SI', 'TA')),
    CONSTRAINT patient_patient_type_default CHECK (patient_type_default IN ('PAYING', 'NON_PAYING')),
    CONSTRAINT patient_allergy_status CHECK (allergy_status IN ('NOT_RECORDED', 'NONE_KNOWN', 'RECORDED')),
    CONSTRAINT patient_status CHECK (status IN ('ACTIVE', 'INACTIVE'))
);

CREATE INDEX patient_nic_idx ON patient.patient (nic) WHERE nic IS NOT NULL;

CREATE TABLE patient.patient_contact (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    patient_id  bigint       NOT NULL REFERENCES patient.patient (id),
    mobile      varchar(20),
    other_phone varchar(20),
    email       varchar(254),
    address     text,
    city_code   varchar(49),
    created_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT patient_contact_patient_id_key UNIQUE (patient_id),
    CONSTRAINT patient_contact_mobile_digits CHECK (mobile ~ '^[0-9]+$'),
    CONSTRAINT patient_contact_other_phone_digits CHECK (other_phone ~ '^[0-9]+$')
);

CREATE TABLE patient.emergency_contact (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    patient_id        bigint       NOT NULL REFERENCES patient.patient (id),
    name              varchar(200) NOT NULL,
    relationship_code varchar(49)  NOT NULL,
    phone             varchar(20)  NOT NULL,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT emergency_contact_name CHECK (btrim(name) <> ''),
    CONSTRAINT emergency_contact_phone_digits CHECK (phone ~ '^[0-9]+$')
);

CREATE INDEX emergency_contact_patient_id_idx ON patient.emergency_contact (patient_id);

CREATE TABLE patient.allergy (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    patient_id        bigint       NOT NULL REFERENCES patient.patient (id),
    substance         varchar(200) NOT NULL,
    allergy_type_code varchar(49),
    reaction          text,
    severity_code     varchar(49),
    state             varchar(20)  NOT NULL DEFAULT 'ACTIVE',
    recorded_by       bigint       NOT NULL REFERENCES core.app_user (id),
    recorded_at       timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT allergy_substance CHECK (btrim(substance) <> ''),
    CONSTRAINT allergy_state CHECK (state IN ('ACTIVE', 'INACTIVE', 'ENTERED_IN_ERROR'))
);

CREATE INDEX allergy_patient_id_idx ON patient.allergy (patient_id);
CREATE INDEX allergy_recorded_by_idx ON patient.allergy (recorded_by);

CREATE TABLE patient.patient_document (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    patient_id   bigint       NOT NULL REFERENCES patient.patient (id),
    storage_key  varchar(500) NOT NULL UNIQUE,
    name         varchar(255) NOT NULL,
    content_type varchar(100) NOT NULL,
    size_bytes   bigint       NOT NULL,
    uploaded_by  bigint       NOT NULL REFERENCES core.app_user (id),
    uploaded_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT patient_document_size_positive CHECK (size_bytes > 0),
    CONSTRAINT patient_document_id_patient_key UNIQUE (id, patient_id)
);

CREATE INDEX patient_document_patient_id_idx ON patient.patient_document (patient_id);
CREATE INDEX patient_document_uploaded_by_idx ON patient.patient_document (uploaded_by);

CREATE TABLE patient.consent (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    patient_id    bigint       NOT NULL REFERENCES patient.patient (id),
    consent_type  varchar(20)  NOT NULL,
    signed_by     varchar(20)  NOT NULL,
    guardian_name varchar(200),
    signed_at     timestamptz  NOT NULL,
    document_id   bigint,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT consent_document_same_patient FOREIGN KEY (document_id, patient_id)
        REFERENCES patient.patient_document (id, patient_id),
    CONSTRAINT consent_type CHECK (consent_type IN ('PDPA', 'PHOTO', 'RESEARCH')),
    CONSTRAINT consent_signed_by CHECK (signed_by IN ('PATIENT', 'GUARDIAN', 'NEXT_OF_KIN')),
    CONSTRAINT consent_signer_name CHECK (signed_by = 'PATIENT' OR coalesce(btrim(guardian_name), '') <> '')
);

CREATE INDEX consent_patient_id_idx ON patient.consent (patient_id);
CREATE INDEX consent_document_id_idx ON patient.consent (document_id) WHERE document_id IS NOT NULL;

-- Patient records are never deleted: they stop being used through patient.status or allergy.state. Triggers also stop
-- a superuser; the REVOKE removes DELETE and TRUNCATE from the table owner.
CREATE FUNCTION patient.forbid_delete() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'patient.% rows are never deleted; set a status instead', TG_TABLE_NAME;
END;
$$;

CREATE TRIGGER patient_no_delete BEFORE DELETE ON patient.patient
    FOR EACH ROW EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER patient_no_truncate BEFORE TRUNCATE ON patient.patient
    FOR EACH STATEMENT EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER patient_contact_no_delete BEFORE DELETE ON patient.patient_contact
    FOR EACH ROW EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER patient_contact_no_truncate BEFORE TRUNCATE ON patient.patient_contact
    FOR EACH STATEMENT EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER emergency_contact_no_delete BEFORE DELETE ON patient.emergency_contact
    FOR EACH ROW EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER emergency_contact_no_truncate BEFORE TRUNCATE ON patient.emergency_contact
    FOR EACH STATEMENT EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER allergy_no_delete BEFORE DELETE ON patient.allergy
    FOR EACH ROW EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER allergy_no_truncate BEFORE TRUNCATE ON patient.allergy
    FOR EACH STATEMENT EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER consent_no_delete BEFORE DELETE ON patient.consent
    FOR EACH ROW EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER consent_no_truncate BEFORE TRUNCATE ON patient.consent
    FOR EACH STATEMENT EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER patient_document_no_delete BEFORE DELETE ON patient.patient_document
    FOR EACH ROW EXECUTE FUNCTION patient.forbid_delete();
CREATE TRIGGER patient_document_no_truncate BEFORE TRUNCATE ON patient.patient_document
    FOR EACH STATEMENT EXECUTE FUNCTION patient.forbid_delete();

REVOKE DELETE, TRUNCATE ON patient.patient, patient.patient_contact, patient.emergency_contact, patient.allergy,
    patient.consent, patient.patient_document FROM PUBLIC, CURRENT_USER;

-- The PID is one number for life: once issued it cannot change.
CREATE FUNCTION patient.protect_pid() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.pid IS DISTINCT FROM OLD.pid THEN
        RAISE EXCEPTION 'patient.pid is permanent and cannot change';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER patient_protect_pid BEFORE UPDATE ON patient.patient
    FOR EACH ROW EXECUTE FUNCTION patient.protect_pid();

-- A record belongs to one patient for life: moving it to another patient would take it off the original chart, which
-- is a delete by another name. A document's storage key is equally permanent.
CREATE FUNCTION patient.protect_patient_id() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.patient_id IS DISTINCT FROM OLD.patient_id THEN
        RAISE EXCEPTION 'patient.% rows cannot move to another patient', TG_TABLE_NAME;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER patient_contact_protect_patient BEFORE UPDATE ON patient.patient_contact
    FOR EACH ROW EXECUTE FUNCTION patient.protect_patient_id();
CREATE TRIGGER emergency_contact_protect_patient BEFORE UPDATE ON patient.emergency_contact
    FOR EACH ROW EXECUTE FUNCTION patient.protect_patient_id();
CREATE TRIGGER allergy_protect_patient BEFORE UPDATE ON patient.allergy
    FOR EACH ROW EXECUTE FUNCTION patient.protect_patient_id();
CREATE TRIGGER consent_protect_patient BEFORE UPDATE ON patient.consent
    FOR EACH ROW EXECUTE FUNCTION patient.protect_patient_id();
CREATE TRIGGER patient_document_protect_patient BEFORE UPDATE ON patient.patient_document
    FOR EACH ROW EXECUTE FUNCTION patient.protect_patient_id();

CREATE FUNCTION patient.protect_storage_key() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.storage_key IS DISTINCT FROM OLD.storage_key THEN
        RAISE EXCEPTION 'patient_document.storage_key is permanent and cannot change';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER patient_document_protect_storage_key BEFORE UPDATE ON patient.patient_document
    FOR EACH ROW EXECUTE FUNCTION patient.protect_storage_key();
