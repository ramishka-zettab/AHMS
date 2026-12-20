-- Registration rules (AHMS-49): the phone digit count and the age below which a guardian signs the privacy notice.
-- The settings module (AHMS-144) does not exist yet, so the rules an admin may change live here, as
-- patient.duplicate_rule does (V012). The defaults are seeded by R__patient_registration_rule.sql; the screen to
-- change them is a follow-up.

CREATE TABLE patient.registration_rule (
    rule_key   varchar(40)  PRIMARY KEY,
    value      integer      NOT NULL,
    updated_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT registration_rule_value_positive CHECK (value > 0),
    -- The phone columns (V010) are varchar(20): a longer digit count would fail every insert.
    CONSTRAINT registration_rule_phone_digits_max CHECK (rule_key <> 'PHONE_DIGITS' OR value <= 20)
);
