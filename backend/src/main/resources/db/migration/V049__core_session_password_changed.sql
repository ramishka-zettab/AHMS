-- AHMS-258: a session can also end because its user changed their own password on another session.
ALTER TABLE core.auth_session
    DROP CONSTRAINT auth_session_end_reason,
    ADD CONSTRAINT auth_session_end_reason
        CHECK (end_reason IN ('LOGOUT', 'TOKEN_REUSE', 'PASSWORD_RESET', 'USER_DISABLED', 'PASSWORD_CHANGED'));
