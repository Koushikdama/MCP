package com.shopmcp.notification.client.push;

import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutureCallback;
import com.google.api.core.ApiFutures;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.MulticastMessage;
import com.google.firebase.messaging.Notification;
import com.google.firebase.messaging.SendResponse;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
@ConditionalOnProperty(prefix = "shopmcp.push", name = "sender", havingValue = "fcm")
public class FcmPushSender implements PushSender {

    static final Set<MessagingErrorCode> INVALID_TOKEN_CODES = Set.of(MessagingErrorCode.UNREGISTERED,
            MessagingErrorCode.INVALID_ARGUMENT, MessagingErrorCode.SENDER_ID_MISMATCH);

    private final FirebaseMessaging messaging;

    public FcmPushSender(FirebaseMessaging messaging) {
        this.messaging = messaging;
    }

    @Override
    public Mono<PushSendResult> send(PushMessage message) {
        return toMono(() -> messaging.sendEachForMulticastAsync(toMulticast(message)))
                .map(response -> toResult(message.tokens(), response.getResponses()));
    }

    static MulticastMessage toMulticast(PushMessage message) {
        return MulticastMessage.builder()
                .addAllTokens(message.tokens())
                .setNotification(Notification.builder()
                        .setTitle(message.title())
                        .setBody(message.body())
                        .build())
                .putAllData(message.data())
                .build();
    }

    static PushSendResult toResult(List<String> tokens, List<SendResponse> responses) {
        int sent = (int) responses.stream().filter(SendResponse::isSuccessful).count();
        List<String> invalidTokens = IntStream.range(0, responses.size())
                .filter(index -> isInvalidToken(responses.get(index)))
                .mapToObj(tokens::get)
                .toList();
        return new PushSendResult(sent, responses.size() - sent, invalidTokens);
    }

    private static boolean isInvalidToken(SendResponse response) {
        FirebaseMessagingException exception = response.getException();
        return !response.isSuccessful() && exception != null
                && INVALID_TOKEN_CODES.contains(exception.getMessagingErrorCode());
    }

    private static Mono<BatchResponse> toMono(Supplier<ApiFuture<BatchResponse>> futureSupplier) {
        return Mono.create(sink -> {
            ApiFuture<BatchResponse> future = futureSupplier.get();
            ApiFutures.addCallback(future, new ApiFutureCallback<>() {
                @Override
                public void onSuccess(BatchResponse result) {
                    sink.success(result);
                }

                @Override
                public void onFailure(Throwable error) {
                    sink.error(error);
                }
            }, MoreExecutors.directExecutor());
            sink.onCancel(() -> future.cancel(false));
        });
    }
}
