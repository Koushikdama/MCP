package com.shopmcp.notification.exception;

import org.springframework.http.HttpStatus;

public class PushDeviceNotFoundException extends ShopException {

    public static final String CODE = "DEVICE_NOT_FOUND";
    private static final String TITLE = "Device not found";

    public PushDeviceNotFoundException(String deviceId) {
        super(CODE, HttpStatus.NOT_FOUND, TITLE, "Device " + deviceId + " was not found.");
    }
}
