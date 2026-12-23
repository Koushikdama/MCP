package com.shopmcp.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.notification.client.email.EmailMessage;
import com.shopmcp.notification.config.EmailProperties;
import com.shopmcp.notification.entity.NotificationType;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class NotificationTemplateRegistryTest {

    private final NotificationTemplateRegistry registry = new NotificationTemplateRegistry(
            new EmailProperties("mock", "ShopMCP <no-reply@shopmcp.dev>", 200));

    @Test
    void everyTypeHasDefaultContent() {
        Arrays.stream(NotificationType.values()).forEach(type -> {
            NotificationContent content = registry.content(type, null, null);
            assertThat(content.title()).isNotBlank();
            assertThat(content.message()).isNotBlank();
        });
    }

    @Test
    void callerTextOverridesDefaults() {
        NotificationContent content = registry.content(NotificationType.LOW_STOCK, "Low stock: Boat", null);

        assertThat(content.title()).isEqualTo("Low stock: Boat");
        assertThat(content.message()).isEqualTo(registry.content(NotificationType.LOW_STOCK, null, null).message());
    }

    @Test
    void emailUsesLayoutAndFallsBackToThere() {
        NotificationContent content = new NotificationContent("Order shipped", "On its way.");

        EmailMessage message = registry.email(new Recipient("u1", "asha@example.com", null, "ACTIVE"), content);

        assertThat(message.from()).isEqualTo("ShopMCP <no-reply@shopmcp.dev>");
        assertThat(message.to()).isEqualTo("asha@example.com");
        assertThat(message.subject()).isEqualTo("[ShopMCP] Order shipped");
        assertThat(message.body()).isEqualTo("Hi there,\n\nOn its way.\n\nRegards,\nTeam ShopMCP");
    }
}
