package com.shopmcp.order.service;

import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.client.dto.NotificationRequestDto;
import com.shopmcp.order.entity.ReturnRequest;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class ReturnNotifier {

    private static final String REFERENCE_TYPE = "RETURN";
    private static final List<String> CHANNELS = List.of("IN_APP", "EMAIL");

    private final NotificationClient client;

    public ReturnNotifier(NotificationClient client) {
        this.client = client;
    }

    public void requested(ReturnRequest request) {
        send("VENDOR", request.vendorId(), "RETURN_REQUESTED", "Return requested", "A customer wants to return "
                + describe(request) + ". Reason: " + request.reason() + ".", request);
    }

    public void completed(ReturnRequest request) {
        send("USER", request.userId(), "RETURN_COMPLETED", "Return accepted", "Your return of " + describe(request)
                + " was accepted. " + request.refundAmount() + " " + request.currency()
                + " was refunded to your original payment method.", request);
    }

    public void rejected(ReturnRequest request) {
        send("USER", request.userId(), "RETURN_REJECTED", "Return not accepted", "Your return of "
                + describe(request) + " was not accepted: " + request.decisionNote(), request);
    }

    private void send(String recipientType, String recipientId, String type, String title, String message,
                      ReturnRequest request) {
        NotificationDispatch.send(client, new NotificationRequestDto(recipientType, recipientId, type, title,
                message, CHANNELS, REFERENCE_TYPE, request.id()));
    }

    private static String describe(ReturnRequest request) {
        return request.quantity() + " x " + request.productName() + " from order " + request.orderNumber();
    }
}
