package com.zettab.ahms.sync;

import com.zettab.ahms.security.AhmsPrincipal;
import java.time.Instant;
import tools.jackson.databind.JsonNode;

/**
 * One change as a handler sees it.
 *
 * @param principal  the signed-in user who uploaded it
 * @param deviceId   the device it came from
 * @param ipAddress  the caller's address, or null
 * @param payload    the change body, in the shape the owning module defined
 * @param eventAt    when it happened on the device
 * @param enteredAt  when the user entered it on the device
 */
public record ChangeContext(
    AhmsPrincipal principal, String deviceId, String ipAddress, JsonNode payload, Instant eventAt,
    Instant enteredAt) {
}
