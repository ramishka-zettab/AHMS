package com.zettab.ahms.identity;

import java.util.Set;

/**
 * The permissions that may be granted as "limited" (AHMS-291): those the code narrows or refuses for a limited holder,
 * and those a default role holds as limited. For any other key a limited grant would act as a full one. A new check of
 * {@code isLimited} for a key adds the key here. Not a setting: it follows what the code does.
 */
final class LimitedGrants {

    static final Set<String> KEYS = Set.of(
        "patient.view", "patient.document.view", "patient.document.upload", "consultation.view",
        "therapy.session.record", "bed.allocate", "prescription.enter", "prescription.verify", "pharmacy.dispense",
        "inventory.view", "catalogue.manage", "transfer.issue", "transfer.receive",
        "store1.view", "store1.receive", "store1.issue", "store1.count",
        "store2.view", "store2.receive", "store2.issue", "store2.count",
        "stock.count.approve", "recipe.manage", "production.record",
        "invoice.discount", "report.financial", "sync.status.view", "conflict.resolve");

    private LimitedGrants() {
    }
}
