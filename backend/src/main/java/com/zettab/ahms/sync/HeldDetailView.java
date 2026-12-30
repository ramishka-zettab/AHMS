package com.zettab.ahms.sync;

import tools.jackson.databind.JsonNode;

/**
 * One held change with what is in its sealed copy.
 *
 * @param payload    the change body, which can hold patient data; null when the copy cannot be opened
 * @param cannotOpen this server has no key for the copy, or it is damaged: the row can only be refused
 */
public record HeldDetailView(HeldView entry, JsonNode payload, boolean cannotOpen) {
}
