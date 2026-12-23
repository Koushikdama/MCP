package com.shopmcp.notification.service;

import com.shopmcp.notification.client.email.EmailMessage;
import com.shopmcp.notification.config.EmailProperties;
import com.shopmcp.notification.entity.NotificationType;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class NotificationTemplateRegistry {

    static final String SUBJECT_PREFIX = "[ShopMCP] ";
    static final String DEFAULT_FIRST_NAME = "there";
    static final String BODY_TEMPLATE = "Hi %s,\n\n%s\n\nRegards,\nTeam ShopMCP";

    private final Map<NotificationType, NotificationContent> defaults;
    private final EmailProperties emailProperties;

    public NotificationTemplateRegistry(EmailProperties emailProperties) {
        this.emailProperties = emailProperties;
        this.defaults = defaultTemplates();
        Set<NotificationType> missing = EnumSet.complementOf(EnumSet.copyOf(defaults.keySet()));
        if (!missing.isEmpty()) {
            throw new IllegalStateException("No default template for notification types " + missing);
        }
    }

    public NotificationContent content(NotificationType type, String title, String message) {
        NotificationContent fallback = defaults.get(type);
        return new NotificationContent(title == null ? fallback.title() : title,
                message == null ? fallback.message() : message);
    }

    public EmailMessage email(Recipient recipient, NotificationContent content) {
        String firstName = recipient.firstName() == null || recipient.firstName().isBlank()
                ? DEFAULT_FIRST_NAME
                : recipient.firstName();
        return new EmailMessage(emailProperties.from(), recipient.email(), subject(content),
                BODY_TEMPLATE.formatted(firstName, content.message()));
    }

    public String subject(NotificationContent content) {
        return SUBJECT_PREFIX + content.title();
    }

    private static Map<NotificationType, NotificationContent> defaultTemplates() {
        Map<NotificationType, NotificationContent> templates = new EnumMap<>(NotificationType.class);
        templates.put(NotificationType.WELCOME, new NotificationContent("Welcome to ShopMCP",
                "Your account is ready. Start browsing products from our vendors."));
        templates.put(NotificationType.ORDER_PLACED, new NotificationContent("Order placed",
                "Your order has been placed. Complete payment within 15 minutes to confirm it."));
        templates.put(NotificationType.ORDER_CONFIRMED, new NotificationContent("Order confirmed",
                "Payment received. Your order is confirmed and the sellers have been notified."));
        templates.put(NotificationType.PAYMENT_FAILED, new NotificationContent("Payment failed",
                "We couldn't process your payment. You can retry until the order expires."));
        templates.put(NotificationType.ORDER_CANCELLED, new NotificationContent("Order cancelled",
                "Your order has been cancelled. Any amount paid will be refunded to the original method."));
        templates.put(NotificationType.ORDER_SHIPPED, new NotificationContent("Order shipped",
                "Good news! Items from your order are on their way."));
        templates.put(NotificationType.ORDER_DELIVERED, new NotificationContent("Order delivered",
                "Your order has been delivered. Thank you for shopping with ShopMCP."));
        templates.put(NotificationType.NEW_ORDER_FOR_VENDOR, new NotificationContent("New order received",
                "You have a new order to fulfil. Ship the items from your vendor orders page."));
        templates.put(NotificationType.VENDOR_APPLICATION_RECEIVED, new NotificationContent("New vendor application",
                "A new vendor application is waiting for review."));
        templates.put(NotificationType.VENDOR_APPROVED, new NotificationContent("Your store is approved",
                "Congratulations! Your store is live. Sign in again to start listing products."));
        templates.put(NotificationType.VENDOR_REJECTED, new NotificationContent("Vendor application not approved",
                "Your application was not approved. See the reason on your vendor profile and re-apply."));
        templates.put(NotificationType.VENDOR_SUSPENDED, new NotificationContent("Your store is suspended",
                "Your store has been suspended and your products are hidden. Contact support for details."));
        templates.put(NotificationType.LOW_STOCK, new NotificationContent("Low stock alert",
                "One of your products is running low. Restock soon to avoid missing orders."));
        return templates;
    }
}
