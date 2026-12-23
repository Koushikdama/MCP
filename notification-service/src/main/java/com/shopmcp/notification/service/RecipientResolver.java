package com.shopmcp.notification.service;

import com.shopmcp.notification.client.UserClient;
import com.shopmcp.notification.client.VendorClient;
import com.shopmcp.notification.entity.RecipientType;
import java.util.List;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class RecipientResolver {

    private final UserClient userClient;
    private final VendorClient vendorClient;

    public RecipientResolver(UserClient userClient, VendorClient vendorClient) {
        this.userClient = userClient;
        this.vendorClient = vendorClient;
    }

    public Mono<List<Recipient>> resolve(RecipientType type, String recipientId) {
        return switch (type) {
            case USER -> Mono.just(List.of(Recipient.ofUserId(recipientId)));
            case VENDOR -> vendorClient.findByIds(List.of(recipientId))
                    .filter(vendor -> recipientId.equals(vendor.id()) && vendor.userId() != null)
                    .map(vendor -> Recipient.ofUserId(vendor.userId()))
                    .distinct(Recipient::userId)
                    .collectList();
            case ADMINS -> userClient.findAdmins()
                    .map(Recipient::from)
                    .distinct(Recipient::userId)
                    .collectList();
        };
    }

    public Mono<Recipient> withEmail(Recipient recipient) {
        if (recipient.hasEmail()) {
            return Mono.just(recipient);
        }
        return userClient.findById(recipient.userId()).map(Recipient::from);
    }
}
