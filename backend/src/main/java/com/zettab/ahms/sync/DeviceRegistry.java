package com.zettab.ahms.sync;

/**
 * Says whether an uploading device is one the hospital registered. The real registry arrives with AHMS-155, which
 * provides a bean of this type ({@link DeviceService}). The device id is the device's short name (REC1, PH1).
 */
public interface DeviceRegistry {

    boolean isActive(String deviceId);

    /** Called after a batch from an active device was processed, so its silence warnings reset. */
    default void recordUpload(String deviceId) {
    }
}
