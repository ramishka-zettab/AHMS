-- AHMS-21: these two settings shared a sort order with raw material shelf lives, which split that list on the
-- Settings screen. The seed (R__core_setting.sql) only inserts, so existing rows are moved here.
UPDATE core.setting SET sort_order = 310 WHERE setting_key = 'limits.medicine_conversion_max';
UPDATE core.setting SET sort_order = 320 WHERE setting_key = 'limits.household_measures_in_orders';
