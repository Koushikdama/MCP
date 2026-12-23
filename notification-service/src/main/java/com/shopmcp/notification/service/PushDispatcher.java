package com.shopmcp.notification.service;

import com.shopmcp.notification.client.push.PushMessage;
import com.shopmcp.notification.client.push.PushSendResult;
import com.shopmcp.notification.client.push.PushSender;
import com.shopmcp.notification.config.PushProperties;
import com.shopmcp.notification.entity.Notification;
import com.shopmcp.notification.entity.PushDevice;
import com.shopmcp.notification.repository.PushDeviceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class PushDispatcher {

    static final String METRIC_PUSH = "notifications.push";
    static final String METRIC_DEVICES_REMOVED = "notifications.push.devices.removed";
    static final String TAG_STATUS = "status";
    static final String STATUS_SENT = "sent";
    static final String STATUS_FAILED = "failed";
    static final String STATUS_ERROR = "error";
    static final String DATA_NOTIFICATION_ID = "notificationId";
    static final String DATA_TYPE = "type";
    static final String DATA_REFERENCE_TYPE = "referenceType";
    static final String DATA_REFERENCE_ID = "referenceId";
    private static final Logger log = LoggerFactory.getLogger(PushDispatcher.class);

    private final PushDeviceRepository deviceRepository;
    private final PushSender pushSender;
    private final PushProperties properties;
    private final MeterRegistry meterRegistry;

    public PushDispatcher(PushDeviceRepository deviceRepository, PushSender pushSender, PushProperties properties,
                          MeterRegistry meterRegistry) {
        this.deviceRepository = deviceRepository;
        this.pushSender = pushSender;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
    }

    public Mono<PushOutcome> push(List<Notification> notifications) {
        return Flux.fromIterable(notifications)
                .flatMap(this::pushOne, properties.concurrency())
                .reduce(PushOutcome.none(), PushOutcome::plus);
    }

    private Mono<PushOutcome> pushOne(Notification notification) {
        return deviceRepository.findByUserId(notification.userId())
                .map(PushDevice::token)
                .collectList()
                .flatMap(tokens -> tokens.isEmpty() ? Mono.just(PushOutcome.none()) : send(notification, tokens))
                .onErrorResume(error -> {
                    meterRegistry.counter(METRIC_PUSH, TAG_STATUS, STATUS_ERROR).increment();
                    log.atWarn().setMessage("Push not sent")
                            .addKeyValue("userId", notification.userId())
                            .addKeyValue("notificationId", notification.id())
                            .setCause(error)
                            .log();
                    return Mono.just(PushOutcome.none());
                });
    }

    private Mono<PushOutcome> send(Notification notification, List<String> tokens) {
        PushMessage message = new PushMessage(tokens, notification.title(), notification.message(),
                data(notification));
        return pushSender.send(message)
                .flatMap(result -> removeInvalid(notification.userId(), result)
                        .thenReturn(new PushOutcome(result.sent(), result.failed())))
                .doOnNext(this::recordOutcome);
    }

    private Mono<Integer> removeInvalid(String userId, PushSendResult result) {
        if (result.invalidTokens().isEmpty()) {
            return Mono.just(0);
        }
        List<String> ids = result.invalidTokens().stream().map(PushDevice::idFor).toList();
        return deviceRepository.deleteByIds(ids)
                .doOnNext(removed -> {
                    meterRegistry.counter(METRIC_DEVICES_REMOVED).increment(removed);
                    log.atInfo().setMessage("Invalid push devices removed")
                            .addKeyValue("userId", userId)
                            .addKeyValue("count", removed)
                            .log();
                });
    }

    private void recordOutcome(PushOutcome outcome) {
        meterRegistry.counter(METRIC_PUSH, TAG_STATUS, STATUS_SENT).increment(outcome.sent());
        meterRegistry.counter(METRIC_PUSH, TAG_STATUS, STATUS_FAILED).increment(outcome.failed());
    }

    static Map<String, String> data(Notification notification) {
        Map<String, String> data = new LinkedHashMap<>();
        data.put(DATA_NOTIFICATION_ID, notification.id());
        data.put(DATA_TYPE, notification.type().name());
        if (notification.referenceType() != null) {
            data.put(DATA_REFERENCE_TYPE, notification.referenceType());
        }
        if (notification.referenceId() != null) {
            data.put(DATA_REFERENCE_ID, notification.referenceId());
        }
        return data;
    }
}
