package com.shopmcp.notification.mapper;

import com.shopmcp.notification.dto.response.PushDeviceResponse;
import com.shopmcp.notification.entity.PushDevice;

public final class PushDeviceMapper {

    private PushDeviceMapper() {
    }

    public static PushDeviceResponse toResponse(PushDevice device) {
        return new PushDeviceResponse(device.id(), device.platform(), device.createdAt(), device.lastSeenAt());
    }
}
