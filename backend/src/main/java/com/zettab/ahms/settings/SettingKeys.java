package com.zettab.ahms.settings;

/**
 * The name of every setting, as seeded by {@code R__core_setting.sql}. Read a value with
 * {@code SettingsService}; a new setting is added to the seed and here in the same change.
 */
public final class SettingKeys {

    public static final String HOSPITAL_NAME = "hospital.name";
    public static final String HOSPITAL_REGISTRATION_NUMBER = "hospital.registration_number";
    public static final String HOSPITAL_ADDRESS = "hospital.address";
    public static final String HOSPITAL_PHONE = "hospital.phone";
    public static final String HOSPITAL_EMAIL = "hospital.email";
    public static final String HOSPITAL_LOGO = "hospital.logo";
    public static final String MONEY_CURRENCY = "money.currency";
    public static final String MONEY_TAX_RATE = "money.tax_rate";
    public static final String MONEY_ROUNDING = "money.rounding";
    public static final String MONEY_CONSULTATION_PRICE_ITEM = "money.consultation_price_item";
    public static final String MONEY_CONSULTATION_FOLLOW_UP_PRICE_ITEM = "money.consultation_follow_up_price_item";
    public static final String SECURITY_IDLE_TIMEOUT = "security.idle_timeout";
    public static final String SECURITY_MFA = "security.mfa";
    public static final String SECURITY_PASSWORD_MIN_LENGTH = "security.password_min_length";
    public static final String SECURITY_RESET_LINK_VALIDITY = "security.reset_link_validity";
    public static final String SECURITY_LOCKOUT_ATTEMPTS = "security.lockout_attempts";
    public static final String SECURITY_ACCESS_TOKEN_LIFETIME = "security.access_token_lifetime";
    public static final String WARD_ROUND_TIMES = "ward.round_times";
    public static final String WARD_VITALS_INTERVAL = "ward.vitals_interval";
    public static final String WARD_MEAL_TIMES = "ward.meal_times";
    public static final String LIMITS_DISCOUNT_AUTO_APPROVE = "limits.discount_auto_approve";
    public static final String LIMITS_PRICE_CHANGE_APPROVAL = "limits.price_change_approval";
    public static final String LIMITS_MINIMUM_ADVANCE = "limits.minimum_advance";
    public static final String LIMITS_CASHIER_DIFFERENCE_ALERT = "limits.cashier_difference_alert";
    public static final String LIMITS_EXPIRY_WARNING = "limits.expiry_warning";
    public static final String LIMITS_GRN_MIN_SHELF_LIFE = "limits.grn_min_shelf_life";
    public static final String LIMITS_PRODUCTION_LOSS = "limits.production_loss";
    public static final String LIMITS_COUNT_TOLERANCE_LABELLED = "limits.count_tolerance_labelled";
    public static final String LIMITS_COUNT_TOLERANCE_RAW = "limits.count_tolerance_raw";
    public static final String LIMITS_DEFAULT_ADVANCE = "limits.default_advance";
    public static final String LIMITS_TOKEN_SLOT = "limits.token_slot";
    public static final String LIMITS_LATE_ARRIVAL = "limits.late_arrival";
    public static final String LIMITS_FOLLOW_UP_WINDOW = "limits.follow_up_window";
    public static final String LIMITS_DUPLICATE_SAME_NAME = "limits.duplicate_same_name";
    public static final String LIMITS_DUPLICATE_SIMILAR_NAME = "limits.duplicate_similar_name";
    public static final String LIMITS_DUPLICATE_SAME_DOB = "limits.duplicate_same_dob";
    public static final String LIMITS_DUPLICATE_SAME_PHONE = "limits.duplicate_same_phone";
    public static final String LIMITS_DUPLICATE_SAME_NIC = "limits.duplicate_same_nic";
    public static final String LIMITS_DUPLICATE_FLAG_THRESHOLD = "limits.duplicate_flag_threshold";
    public static final String LIMITS_DUPLICATE_NAME_MAX_EDITS = "limits.duplicate_name_max_edits";
    public static final String LIMITS_MEDICINE_CONVERSION_MAX = "limits.medicine_conversion_max";
    public static final String LIMITS_HOUSEHOLD_MEASURES_IN_ORDERS = "limits.household_measures_in_orders";
    public static final String OFFLINE_UPLOAD_WARNING = "offline.upload_warning";
    public static final String OFFLINE_ADMIN_ALERT = "offline.admin_alert";
    public static final String OFFLINE_HISTORY_MONTHS = "offline.history_months";

    private SettingKeys() {
    }
}
