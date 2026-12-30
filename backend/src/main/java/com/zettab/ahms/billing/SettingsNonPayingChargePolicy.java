package com.zettab.ahms.billing;

import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import org.springframework.stereotype.Component;

/** Reads the admin's settings for what a non-paying patient is charged. Unset means no charge. */
@Component
class SettingsNonPayingChargePolicy implements NonPayingChargePolicy {

    private static final String CHARGE = "YES";

    private final SettingsService settings;

    SettingsNonPayingChargePolicy(SettingsService settings) {
        this.settings = settings;
    }

    @Override
    public boolean isChargeable(ChargeKind kind) {
        return switch (kind) {
            case CONSULTATION -> false;   // Q10: consultation is free; OPD sends no charge for it
            case BED -> chargedBy(SettingKeys.MONEY_NON_PAYING_CHARGES_BED);
            case MEALS -> chargedBy(SettingKeys.MONEY_NON_PAYING_CHARGES_MEALS);
            case THERAPY -> chargedBy(SettingKeys.MONEY_NON_PAYING_CHARGES_THERAPY);
            case PHARMACY -> chargedBy(SettingKeys.MONEY_NON_PAYING_CHARGES_PHARMACY);
            case SERVICE -> chargedBy(SettingKeys.MONEY_NON_PAYING_CHARGES_SERVICE);
            case PACKAGE -> chargedBy(SettingKeys.MONEY_NON_PAYING_CHARGES_PACKAGE);
            case OIL -> chargedBy(SettingKeys.MONEY_NON_PAYING_CHARGES_OIL);
        };
    }

    private boolean chargedBy(String key) {
        return settings.text(key).map(CHARGE::equals).orElse(false);
    }
}
