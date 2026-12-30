-- AHMS-273: uploads are ordered per author, so two people's changes from one computer can arrive out of number order.
-- A remembered run of edits is therefore only the same author's, up to their latest change number. Rows written
-- before this script have no author and count as no run, so a later edit on them is shown to a person.

ALTER TABLE sync.device_edit
    ADD COLUMN user_id  varchar(100),
    ADD COLUMN last_seq bigint;
