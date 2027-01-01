package com.zettab.ahms.identity;

import java.util.Set;

/**
 * The permissions that may be granted as "limited" (AHMS-291): those the code narrows or refuses for a limited holder.
 * For any other key a limited grant acts as a full one at some or all of the places that accept it:
 * {@code inventory.receive} and {@code settings.edit} are refused for a limited holder in some places only, so they are
 * left out too. A key that every such place narrows is added here. Not a setting: it follows what the code does.
 */
final class LimitedGrants {

    static final Set<String> KEYS = Set.of(
        "patient.view", "patient.document.view", "patient.document.upload", "consultation.view",
        "prescription.enter", "prescription.verify", "pharmacy.dispense",
        "inventory.view", "inventory.adjust", "catalogue.manage", "transfer.issue",
        "store1.receive", "store1.count", "store2.receive", "store2.count", "stock.count.approve",
        "conflict.resolve", "bed.allocate", "package.sell");

    private LimitedGrants() {
    }
}
