-- Seed for the duplicate detection rules (AHMS-56). Repeatable: runs again whenever this file changes.
-- Adds missing rules only. It never updates a row, so a value an admin changed survives. Defaults are the ones given in
-- the Jira issue: a score of this much per matching field, flagged at FLAG_THRESHOLD or more. SIMILAR_NAME_MAX_EDITS
-- is how many single-character edits two names may differ by and still count as similar.

INSERT INTO patient.duplicate_rule (rule_key, value)
VALUES
    ('SAME_NAME',              55),
    ('SIMILAR_NAME',           30),
    ('SAME_DOB',               30),
    ('SAME_PHONE',             40),
    ('SAME_NIC',               70),
    ('FLAG_THRESHOLD',         30),
    ('SIMILAR_NAME_MAX_EDITS',  2)
ON CONFLICT (rule_key) DO NOTHING;
