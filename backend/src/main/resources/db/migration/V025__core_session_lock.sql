-- Server-side idle lock (AHMS-257). A locked session is never unlocked: the password signs in again and makes a new
-- one. New nullable column only: every existing session stays unlocked.

ALTER TABLE core.auth_session
    ADD COLUMN lock_state varchar(10),                             -- null while the session is unlocked
    ADD CONSTRAINT auth_session_lock_state CHECK (lock_state IN ('LOCKED', 'DISPLAY'));
