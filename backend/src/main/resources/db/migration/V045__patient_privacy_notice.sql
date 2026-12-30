-- Privacy notice versions and fuller consent records (AHMS-68). A notice's wording is never changed: a new wording is
-- a new version, so each consent says exactly what was signed. Version 1 is a draft, not approved by the hospital (Q9).

CREATE TABLE patient.privacy_notice (
    version     integer PRIMARY KEY CONSTRAINT privacy_notice_version_positive CHECK (version > 0),
    text_en     text        NOT NULL,
    text_si     text        NOT NULL,
    text_ta     text        NOT NULL,
    approved_by bigint      REFERENCES core.app_user (id),
    approved_at timestamptz,          -- null while the wording is a draft
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT privacy_notice_text CHECK (btrim(text_en) <> '' AND btrim(text_si) <> '' AND btrim(text_ta) <> '')
);

CREATE FUNCTION patient.protect_privacy_notice() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' OR NEW.version <> OLD.version OR NEW.text_en <> OLD.text_en
       OR NEW.text_si <> OLD.text_si OR NEW.text_ta <> OLD.text_ta THEN
        RAISE EXCEPTION 'the wording of a privacy notice version cannot be changed or removed'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER privacy_notice_protect BEFORE UPDATE OR DELETE ON patient.privacy_notice
    FOR EACH ROW EXECUTE FUNCTION patient.protect_privacy_notice();
CREATE TRIGGER privacy_notice_no_truncate BEFORE TRUNCATE ON patient.privacy_notice
    FOR EACH STATEMENT EXECUTE FUNCTION patient.protect_privacy_notice();

INSERT INTO patient.privacy_notice (version, text_en, text_si, text_ta) VALUES (1,
    'The hospital collects your personal and health information to register you, treat you, bill for your care and meet its legal duties. Staff see only what their work needs. Records are kept for the periods the law requires. You may ask to see or correct your information. Photographs and research use need your separate consent, and refusing either does not affect your care.',
    'ඔබව ලියාපදිංචි කිරීමට, ප්‍රතිකාර කිරීමට, ගාස්තු අය කිරීමට සහ නීතිමය වගකීම් ඉටු කිරීමට රෝහල ඔබේ පුද්ගලික හා සෞඛ්‍ය තොරතුරු රැස් කරයි. කාර්ය මණ්ඩලයට පෙනෙන්නේ ඔවුන්ගේ රාජකාරියට අවශ්‍ය තොරතුරු පමණි. නීතියෙන් නියම කර ඇති කාලයන් සඳහා වාර්තා තබා ගනු ලැබේ. ඔබේ තොරතුරු බැලීමට හෝ නිවැරදි කිරීමට ඔබට ඉල්ලිය හැකිය. ඡායාරූප ගැනීමට සහ පර්යේෂණ සඳහා භාවිතයට ඔබේ වෙනම කැමැත්ත අවශ්‍ය වන අතර, ඒවා ප්‍රතික්ෂේප කිරීම ඔබේ ප්‍රතිකාරයට බලපාන්නේ නැත.',
    'உங்களைப் பதிவு செய்யவும், சிகிச்சை அளிக்கவும், கட்டணம் விதிக்கவும், சட்டக் கடமைகளை நிறைவேற்றவும் மருத்துவமனை உங்கள் தனிப்பட்ட மற்றும் சுகாதாரத் தகவல்களைச் சேகரிக்கிறது. பணியாளர்கள் தங்கள் பணிக்குத் தேவையானவற்றை மட்டுமே பார்ப்பார்கள். சட்டம் கோரும் காலங்களுக்குப் பதிவுகள் வைத்திருக்கப்படும். உங்கள் தகவல்களைப் பார்க்க அல்லது திருத்தக் கோரலாம். புகைப்படங்களுக்கும் ஆய்வுப் பயன்பாட்டுக்கும் உங்கள் தனியான சம்மதம் தேவை; அவற்றை மறுப்பது உங்கள் சிகிச்சையைப் பாதிக்காது.');

-- Nullable: rows written before this have none of these. Every new row is written with the staff member and version.
ALTER TABLE patient.consent
    ADD COLUMN guardian_relationship_code varchar(49),
    ADD COLUMN recorded_by bigint REFERENCES core.app_user (id),
    ADD COLUMN notice_version integer REFERENCES patient.privacy_notice (version);

CREATE INDEX consent_recorded_by_idx ON patient.consent (recorded_by);
CREATE INDEX consent_notice_version_idx ON patient.consent (notice_version);
