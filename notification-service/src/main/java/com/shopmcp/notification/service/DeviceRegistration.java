package com.shopmcp.notification.service;

import com.shopmcp.notification.dto.response.PushDeviceResponse;

public record DeviceRegistration(PushDeviceResponse device, boolean created) {
}
