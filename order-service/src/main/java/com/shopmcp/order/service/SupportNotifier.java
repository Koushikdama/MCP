package com.shopmcp.order.service;

import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.client.dto.NotificationRequestDto;
import com.shopmcp.order.entity.SupportQuery;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class SupportNotifier {

    private static final String REFERENCE_TYPE = "SUPPORT_QUERY";
    private static final List<String> IN_APP_ONLY = List.of("IN_APP");
    private static final List<String> IN_APP_AND_EMAIL = List.of("IN_APP", "EMAIL");

    private final NotificationClient client;

    public SupportNotifier(NotificationClient client) {
        this.client = client;
    }

    public void customerWrote(SupportQuery query) {
        send("ADMINS", null, "SUPPORT_QUERY_RECEIVED", "Customer message", "A customer wrote about \""
                + query.subject() + "\".", IN_APP_ONLY, query);
    }

    public void staffReplied(SupportQuery query) {
        send("USER", query.userId(), "SUPPORT_REPLY", "We replied to your message", "There is a new reply to \""
                + query.subject() + "\".", IN_APP_AND_EMAIL, query);
    }

    public void closed(SupportQuery query) {
        send("USER", query.userId(), "SUPPORT_CLOSED", "Your message was closed", "\"" + query.subject()
                + "\" is now closed. Send a new message if you still need help.", IN_APP_ONLY, query);
    }

    private void send(String recipientType, String recipientId, String type, String title, String message,
                      List<String> channels, SupportQuery query) {
        NotificationDispatch.send(client, new NotificationRequestDto(recipientType, recipientId, type, title,
                message, channels, REFERENCE_TYPE, query.id()));
    }
}
