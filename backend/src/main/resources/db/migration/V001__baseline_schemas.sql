-- Baseline: one schema per module owner, so later migrations only add tables.
-- The list follows the docs/database.md outline in plan.md (AHMS-47 will write the full document).
-- Tables, constraints and indexes arrive with each module's own migration (V002 and later).

CREATE SCHEMA IF NOT EXISTS core;       -- identity, settings, reference data, numbering
CREATE SCHEMA IF NOT EXISTS patient;
CREATE SCHEMA IF NOT EXISTS opd;
CREATE SCHEMA IF NOT EXISTS clinical;
CREATE SCHEMA IF NOT EXISTS ayurveda;
CREATE SCHEMA IF NOT EXISTS treatment;
CREATE SCHEMA IF NOT EXISTS ipd;
CREATE SCHEMA IF NOT EXISTS pharmacy;
CREATE SCHEMA IF NOT EXISTS stores;
CREATE SCHEMA IF NOT EXISTS mfg;
CREATE SCHEMA IF NOT EXISTS billing;
CREATE SCHEMA IF NOT EXISTS sync;
CREATE SCHEMA IF NOT EXISTS audit;
