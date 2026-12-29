package com.zettab.ahms.sync;

/**
 * Says whether an uploading device is one the hospital registered. The real registry arrives with AHMS-155, which
 * provides a bean of this type ({@link DeviceService}). The device id is the device's short name (REC1, PH1).
 */
public interface DeviceRegistry {

    boolean isActive(String deviceId);

    /** True when the credential is the one of the active device with this short name. */
    boolean accepts(String deviceId, String credential);

    /** Called after a batch from an active device was processed (even if some changes were refused), so its
     * silence warnings reset. A failure here never fails the upload. */
    default void recordUpload(String deviceId) {
    }
}
