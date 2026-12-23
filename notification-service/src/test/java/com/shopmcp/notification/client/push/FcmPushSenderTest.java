package com.shopmcp.notification.client.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.api.core.ApiFutures;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.MulticastMessage;
import com.google.firebase.messaging.SendResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class FcmPushSenderTest {

    private static final PushMessage MESSAGE = new PushMessage(List.of("ok", "gone", "busy", "bad"),
            "Order confirmed", "Payment received.", Map.of("notificationId", "n-1"));

    @Test
    void invalidTokensAreReportedAndTemporaryFailuresAreNot() {
        List<SendResponse> responses = List.of(success(), failure(MessagingErrorCode.UNREGISTERED),
                failure(MessagingErrorCode.UNAVAILABLE), failure(MessagingErrorCode.INVALID_ARGUMENT));

        PushSendResult result = FcmPushSender.toResult(MESSAGE.tokens(), responses);

        assertThat(result.sent()).isEqualTo(1);
        assertThat(result.failed()).isEqualTo(3);
        assertThat(result.invalidTokens()).containsExactly("gone", "bad");
    }

    @Test
    void sendUsesMulticastAndMapsTheBatchResponse() {
        FirebaseMessaging messaging = mock(FirebaseMessaging.class);
        BatchResponse batch = mock(BatchResponse.class);
        List<SendResponse> responses = List.of(success(), failure(MessagingErrorCode.UNREGISTERED), success(),
                success());
        when(batch.getResponses()).thenReturn(responses);
        when(messaging.sendEachForMulticastAsync(any(MulticastMessage.class)))
                .thenReturn(ApiFutures.immediateFuture(batch));

        StepVerifier.create(new FcmPushSender(messaging).send(MESSAGE))
                .expectNext(new PushSendResult(3, 1, List.of("gone")))
                .verifyComplete();
    }

    @Test
    void transportFailureIsAnError() {
        FirebaseMessaging messaging = mock(FirebaseMessaging.class);
        when(messaging.sendEachForMulticastAsync(any(MulticastMessage.class)))
                .thenReturn(ApiFutures.immediateFailedFuture(new IllegalStateException("no network")));

        StepVerifier.create(new FcmPushSender(messaging).send(MESSAGE))
                .expectErrorMessage("no network")
                .verify();
    }

    private static SendResponse success() {
        SendResponse response = mock(SendResponse.class);
        when(response.isSuccessful()).thenReturn(true);
        return response;
    }

    private static SendResponse failure(MessagingErrorCode code) {
        FirebaseMessagingException exception = mock(FirebaseMessagingException.class);
        when(exception.getMessagingErrorCode()).thenReturn(code);
        SendResponse response = mock(SendResponse.class);
        when(response.isSuccessful()).thenReturn(false);
        when(response.getException()).thenReturn(exception);
        return response;
    }
}
