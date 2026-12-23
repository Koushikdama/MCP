package com.shopmcp.vendor.service;

import com.shopmcp.vendor.client.NotificationClient;
import com.shopmcp.vendor.client.dto.NotificationChannel;
import com.shopmcp.vendor.client.dto.NotificationRequestDto;
import com.shopmcp.vendor.client.dto.NotificationType;
import com.shopmcp.vendor.client.dto.RecipientType;
import com.shopmcp.vendor.entity.Vendor;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class VendorNotifier {

    static final String REFERENCE_TYPE = "VENDOR";
    static final String APPLICATION_TITLE = "New vendor application";
    static final String APPLICATION_MESSAGE = "%s applied to become a vendor and is waiting for review.";
    static final String APPROVED_TITLE = "Your store is approved";
    static final String APPROVED_MESSAGE = "%s is now live. You can start listing products.";
    static final String REJECTED_TITLE = "Your vendor application was rejected";
    static final String REJECTED_MESSAGE = "Your application for %s was rejected. Reason: %s";
    static final String SUSPENDED_TITLE = "Your store is suspended";
    static final String SUSPENDED_MESSAGE = "%s has been suspended. Reason: %s";
    static final String REACTIVATED_TITLE = "Your store is active again";
    static final String REACTIVATED_MESSAGE = "%s is active again and your products are visible.";

    private static final Logger log = LoggerFactory.getLogger(VendorNotifier.class);
    private static final List<NotificationChannel> ADMIN_CHANNELS = List.of(NotificationChannel.IN_APP);
    private static final List<NotificationChannel> OWNER_CHANNELS =
            List.of(NotificationChannel.IN_APP, NotificationChannel.EMAIL);

    private final NotificationClient notificationClient;

    public VendorNotifier(NotificationClient notificationClient) {
        this.notificationClient = notificationClient;
    }

    public Mono<Void> applicationReceived(Vendor vendor) {
        return fireAndForget(new NotificationRequestDto(RecipientType.ADMINS, null,
                NotificationType.VENDOR_APPLICATION_RECEIVED, APPLICATION_TITLE,
                APPLICATION_MESSAGE.formatted(storeName(vendor)), ADMIN_CHANNELS, REFERENCE_TYPE, vendor.id()));
    }

    public Mono<Void> approved(Vendor vendor) {
        return toOwner(vendor, NotificationType.VENDOR_APPROVED, APPROVED_TITLE,
                APPROVED_MESSAGE.formatted(storeName(vendor)));
    }

    public Mono<Void> rejected(Vendor vendor) {
        return toOwner(vendor, NotificationType.VENDOR_REJECTED, REJECTED_TITLE,
                REJECTED_MESSAGE.formatted(storeName(vendor), vendor.rejectionReason()));
    }

    public Mono<Void> suspended(Vendor vendor) {
        return toOwner(vendor, NotificationType.VENDOR_SUSPENDED, SUSPENDED_TITLE,
                SUSPENDED_MESSAGE.formatted(storeName(vendor), vendor.suspensionReason()));
    }

    public Mono<Void> reactivated(Vendor vendor) {
        return toOwner(vendor, NotificationType.VENDOR_APPROVED, REACTIVATED_TITLE,
                REACTIVATED_MESSAGE.formatted(storeName(vendor)));
    }

    private Mono<Void> toOwner(Vendor vendor, NotificationType type, String title, String message) {
        return fireAndForget(new NotificationRequestDto(RecipientType.USER, vendor.userId(), type, title, message,
                OWNER_CHANNELS, REFERENCE_TYPE, vendor.id()));
    }

    private Mono<Void> fireAndForget(NotificationRequestDto request) {
        return Mono.deferContextual(context -> {
            notificationClient.send(request)
                    .contextWrite(context)
                    .onErrorResume(error -> {
                        log.atWarn().setMessage("Notification send failed")
                                .addKeyValue("type", request.type())
                                .addKeyValue("referenceId", request.referenceId())
                                .addKeyValue("error", error.getMessage())
                                .log();
                        return Mono.empty();
                    })
                    .subscribe();
            return Mono.empty();
        });
    }

    private static String storeName(Vendor vendor) {
        return vendor.profile().storeName();
    }
}
