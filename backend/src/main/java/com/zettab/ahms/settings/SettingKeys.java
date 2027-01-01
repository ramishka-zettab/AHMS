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
    public static final String MONEY_NON_PAYING_CHARGES_BED =
        "money.non_paying_charges_bed";
    public static final String MONEY_NON_PAYING_CHARGES_MEALS =
        "money.non_paying_charges_meals";
    public static final String MONEY_NON_PAYING_CHARGES_THERAPY =
        "money.non_paying_charges_therapy";
    public static final String MONEY_NON_PAYING_CHARGES_PHARMACY =
        "money.non_paying_charges_pharmacy";
    public static final String MONEY_NON_PAYING_CHARGES_SERVICE =
        "money.non_paying_charges_service";
    public static final String MONEY_NON_PAYING_CHARGES_PACKAGE =
        "money.non_paying_charges_package";
    public static final String MONEY_NON_PAYING_CHARGES_OIL =
        "money.non_paying_charges_oil";
    public static final String SECURITY_IDLE_TIMEOUT = "security.idle_timeout";
    public static final String SECURITY_MFA = "security.mfa";
    public static final String SECURITY_PASSWORD_MIN_LENGTH = "security.password_min_length";
    public static final String SECURITY_RESET_LINK_VALIDITY = "security.reset_link_validity";
    public static final String SECURITY_LOCKOUT_ATTEMPTS = "security.lockout_attempts";
    public static final String SECURITY_ACCESS_TOKEN_LIFETIME = "security.access_token_lifetime";
    public static final String SECURITY_SESSION_MAX_LENGTH = "security.session_max_length";
    public static final String SECURITY_DOCUMENT_LINK_VALIDITY = "security.document_link_validity";
    public static final String WARD_ROUND_TIMES = "ward.round_times";
    public static final String WARD_VITALS_INTERVAL = "ward.vitals_interval";
    public static final String WARD_MEAL_TIMES = "ward.meal_times";
    public static final String WARD_THERAPY_SLOT_TIMES = "ward.therapy_slot_times";
    public static final String WARD_THERAPY_BUFFER = "ward.therapy_buffer";
    public static final String WARD_THERAPY_SAME_SEX = "ward.therapy_same_sex";
    public static final String WARD_HEAT_BP_SYSTOLIC_MIN = "ward.heat_bp_systolic_min";
    public static final String WARD_HEAT_BP_SYSTOLIC_MAX = "ward.heat_bp_systolic_max";
    public static final String WARD_HEAT_BP_DIASTOLIC_MIN = "ward.heat_bp_diastolic_min";
    public static final String WARD_HEAT_BP_DIASTOLIC_MAX = "ward.heat_bp_diastolic_max";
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
    public static final String LIMITS_PACKAGE_VALIDITY = "limits.package_validity";
    public static final String LIMITS_PACKAGE_CANCEL_WINDOW = "limits.package_cancel_window";
    public static final String LIMITS_PACKAGE_NEARLY_USED = "limits.package_nearly_used";
    public static final String LIMITS_DUPLICATE_SAME_NAME = "limits.duplicate_same_name";
    public static final String LIMITS_DUPLICATE_SIMILAR_NAME = "limits.duplicate_similar_name";
    public static final String LIMITS_DUPLICATE_SAME_DOB = "limits.duplicate_same_dob";
    public static final String LIMITS_DUPLICATE_SAME_PHONE = "limits.duplicate_same_phone";
    public static final String LIMITS_DUPLICATE_SAME_NIC = "limits.duplicate_same_nic";
    public static final String LIMITS_DUPLICATE_FLAG_THRESHOLD = "limits.duplicate_flag_threshold";
    public static final String LIMITS_DUPLICATE_NAME_MAX_EDITS = "limits.duplicate_name_max_edits";
    /** Read through the raw material kind code (AHMS-21): limits.shelf_life_ and the code in lower case. */
    public static final String LIMITS_SHELF_LIFE_BARK = "limits.shelf_life_bark";
    public static final String LIMITS_SHELF_LIFE_ROOTS = "limits.shelf_life_roots";
    public static final String LIMITS_SHELF_LIFE_SEEDS = "limits.shelf_life_seeds";
    public static final String LIMITS_SHELF_LIFE_POWDER = "limits.shelf_life_powder";
    public static final String LIMITS_SHELF_LIFE_OIL = "limits.shelf_life_oil";
    public static final String LIMITS_SHELF_LIFE_MILK = "limits.shelf_life_milk";
    public static final String LIMITS_SHELF_LIFE_GHEE = "limits.shelf_life_ghee";
    public static final String LIMITS_SHELF_LIFE_RESIN = "limits.shelf_life_resin";
    public static final String LIMITS_SHELF_LIFE_BINDER = "limits.shelf_life_binder";
    public static final String LIMITS_SHELF_LIFE_FRESH_LEAVES = "limits.shelf_life_fresh_leaves";
    public static final String LIMITS_MEDICINE_CONVERSION_MAX = "limits.medicine_conversion_max";
    public static final String LIMITS_HOUSEHOLD_MEASURES_IN_ORDERS = "limits.household_measures_in_orders";
    public static final String OFFLINE_UPLOAD_WARNING = "offline.upload_warning";
    public static final String OFFLINE_ADMIN_ALERT = "offline.admin_alert";
    public static final String LIMITS_DOCUMENT_MAX_SIZE = "limits.document_max_size";
    public static final String OFFLINE_HISTORY_MONTHS = "offline.history_months";

    private SettingKeys() {
    }
}
