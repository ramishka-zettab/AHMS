package com.zettab.ahms.sync;

import java.time.Instant;

/** A device as the admin list shows it: its details plus the silence warning at the time of the request. */
public record DeviceView(
    long id,
    String shortName,
    String department,
    boolean wardMain,
    DeviceStatus status,
    String registeredBy,
    Instant registeredAt,
    String revokedBy,
    Instant revokedAt,
    Instant lastUploadAt,
    UploadWarning warning) {

    static DeviceView of(Device d, UploadWarning warning) {
        return new DeviceView(d.id(), d.shortName(), d.department(), d.wardMain(), d.status(), d.registeredBy(),
            d.registeredAt(), d.revokedBy(), d.revokedAt(), d.lastUploadAt(), warning);
    }
}
