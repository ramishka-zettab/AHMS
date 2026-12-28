-- Queue (AHMS-89): where each token stands, whose queue it is in, and when the patient arrived, was called and was
-- seen. The queue status is separate from the visit status: a seen patient's visit is completed and charged later.
-- Only changes opd.queue_token, which nothing has written to before this script.

ALTER TABLE opd.queue_token
    ADD COLUMN doctor_id  bigint      NOT NULL REFERENCES opd.doctor_profile (id),
    ADD COLUMN status     varchar(20) NOT NULL DEFAULT 'WAITING',
    ADD COLUMN arrived_at timestamptz NOT NULL,
    ADD COLUMN slot_at    timestamptz,          -- the booked time; null for a walk-in
    ADD COLUMN called_at  timestamptz,
    ADD COLUMN seen_at    timestamptz,
    ADD CONSTRAINT queue_token_status CHECK (status IN ('WAITING', 'CALLED', 'SEEN')),
    ADD CONSTRAINT queue_token_times CHECK ((status <> 'WAITING') = (called_at IS NOT NULL)
        AND (status = 'SEEN') = (seen_at IS NOT NULL));

CREATE INDEX queue_token_doctor_id_idx ON opd.queue_token (doctor_id, token_date);

-- A doctor has one patient at a time.
CREATE UNIQUE INDEX queue_token_one_called_key ON opd.queue_token (doctor_id, token_date) WHERE status = 'CALLED';
