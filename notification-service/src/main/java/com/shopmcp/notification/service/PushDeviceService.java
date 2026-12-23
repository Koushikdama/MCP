package com.shopmcp.notification.service;

import com.shopmcp.notification.config.PushProperties;
import com.shopmcp.notification.dto.request.RegisterDeviceRequest;
import com.shopmcp.notification.dto.response.PushDeviceResponse;
import com.shopmcp.notification.entity.PushDevice;
import com.shopmcp.notification.exception.PushDeviceNotFoundException;
import com.shopmcp.notification.mapper.PushDeviceMapper;
import com.shopmcp.notification.repository.PushDeviceRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class PushDeviceService {

    private static final Logger log = LoggerFactory.getLogger(PushDeviceService.class);

    private final PushDeviceRepository deviceRepository;
    private final PushProperties properties;
    private final Clock clock;

    public PushDeviceService(PushDeviceRepository deviceRepository, PushProperties properties, Clock clock) {
        this.deviceRepository = deviceRepository;
        this.properties = properties;
        this.clock = clock;
    }

    public Mono<DeviceRegistration> register(String userId, RegisterDeviceRequest request) {
        return Mono.defer(() -> {
            Instant now = clock.instant();
            return deviceRepository.findById(PushDevice.idFor(request.token()))
                    .map(existing -> existing.belongsTo(userId)
                            ? new Pending(existing.seen(request.platform(), now), false)
                            : moved(existing, userId, request, now))
                    .switchIfEmpty(Mono.fromSupplier(() -> new Pending(
                            PushDevice.create(userId, request.token(), request.platform(), now), true)))
                    .flatMap(pending -> deviceRepository.save(pending.device())
                            .then(trim(userId))
                            .thenReturn(new DeviceRegistration(PushDeviceMapper.toResponse(pending.device()),
                                    pending.created())));
        });
    }

    public Mono<List<PushDeviceResponse>> list(String userId) {
        return deviceRepository.findByUserId(userId).map(PushDeviceMapper::toResponse).collectList();
    }

    public Mono<Void> remove(String userId, String deviceId) {
        return deviceRepository.deleteOwned(deviceId, userId)
                .filter(Boolean::booleanValue)
                .switchIfEmpty(Mono.error(() -> new PushDeviceNotFoundException(deviceId)))
                .then();
    }

    private Pending moved(PushDevice existing, String userId, RegisterDeviceRequest request, Instant now) {
        log.atInfo().setMessage("Push device moved to another user")
                .addKeyValue("deviceId", existing.id())
                .log();
        return new Pending(PushDevice.create(userId, request.token(), request.platform(), now), true);
    }

    private Mono<Integer> trim(String userId) {
        return deviceRepository.findByUserId(userId)
                .skip(properties.maxDevicesPerUser())
                .map(PushDevice::id)
                .collectList()
                .flatMap(deviceRepository::deleteByIds);
    }

    private record Pending(PushDevice device, boolean created) {
    }
}
