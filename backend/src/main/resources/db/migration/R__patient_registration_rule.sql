-- Seed for the patient registration rules (AHMS-49). Repeatable: runs again whenever this file changes.
-- Adds missing rules only. It never updates a row, so a value an admin changed survives.
--   PHONE_DIGITS    = 10. Source: Jira AHMS-46, "10 digits (format from settings)".
--   ADULT_AGE_YEARS = 18. Source: hospital question Q9 standard default ("guardian for under 18"). Proposed, the owner
--                     approved building on it on 2026-12-19; hospital and legal approval is pending.

INSERT INTO patient.registration_rule (rule_key, value)
VALUES
    ('PHONE_DIGITS',    10),
    ('ADULT_AGE_YEARS', 18)
ON CONFLICT (rule_key) DO NOTHING;
