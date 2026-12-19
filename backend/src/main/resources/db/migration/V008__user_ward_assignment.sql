-- Per-user ward assignment (AHMS-240): the wards a user belongs to, for the nurse data scope ("own ward only").
-- ward_code has no foreign key yet and is text like core.user_store_scope.location_code: the ward table arrives with
-- the inpatient module, which will add the key then. It matches AhmsPrincipal.wardIds(), a set of text ids.
-- No ward rows are seeded: wards are hospital data that an admin assigns.

CREATE TABLE core.user_ward (
    user_id   bigint      NOT NULL REFERENCES core.app_user (id) ON DELETE CASCADE,
    ward_code varchar(50) NOT NULL,
    PRIMARY KEY (user_id, ward_code)
);
