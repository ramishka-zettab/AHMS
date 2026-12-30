-- Cancelling doctor leave (AHMS-277). A cancelled entry is kept and no longer counts; who cancelled it is audited.
ALTER TABLE opd.leave ADD COLUMN cancelled_at timestamptz;
