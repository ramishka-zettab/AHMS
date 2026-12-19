package com.zettab.ahms.sync;

/**
 * Says whether an uploading device is one the hospital registered. The real registry arrives with AHMS-155, which
 * provides a bean of this type and so replaces {@link DefaultDeviceRegistry}.
 */
public interface DeviceRegistry {

    boolean isActive(String deviceId);
}
