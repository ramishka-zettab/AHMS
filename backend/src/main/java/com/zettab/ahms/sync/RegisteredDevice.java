package com.zettab.ahms.sync;

/**
 * The result of registering a computer. {@code credential} is the only time the secret exists in clear text:
 * the client must store it (AHMS-156); the server keeps just its hash.
 */
public record RegisteredDevice(Device device, String credential) {

    @Override
    public String toString() {
        return "RegisteredDevice[device=" + device + ", credential=***]";
    }
}
