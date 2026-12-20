-- Sync upload, far-past and extreme times (AHMS-248): a change refused as INVALID_TIME may carry a time that
-- PostgreSQL cannot store (before 4713 BC or after 294276 AD), so its idempotency row keeps NULL for a time that is
-- outside the accepted window. The audit row still holds the times as sent. Every other row keeps both times.
-- Loosening NOT NULL never fails on existing data, and every existing row already has both times.

ALTER TABLE sync.idempotency ALTER COLUMN event_at DROP NOT NULL;
ALTER TABLE sync.idempotency ALTER COLUMN entered_at DROP NOT NULL;

ALTER TABLE sync.idempotency ADD CONSTRAINT idempotency_time_present_unless_invalid_time
    -- IS NOT DISTINCT FROM: an applied row has no result_code, and "NULL = ..." would let the CHECK pass.
    CHECK (result_code IS NOT DISTINCT FROM 'INVALID_TIME' OR (event_at IS NOT NULL AND entered_at IS NOT NULL));
