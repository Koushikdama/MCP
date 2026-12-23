package com.shopmcp.vendor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.vendor.client.NotificationClient;
import com.shopmcp.vendor.client.dto.NotificationChannel;
import com.shopmcp.vendor.client.dto.NotificationRequestDto;
import com.shopmcp.vendor.client.dto.NotificationType;
import com.shopmcp.vendor.client.dto.RecipientType;
import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.exception.DownstreamUnavailableException;
import com.shopmcp.vendor.support.VendorFixtures;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class VendorNotifierTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String VENDOR_ID = "33333333-3333-4333-8333-333333333333";
    private static final String OWNER_ID = "11111111-1111-4111-8111-111111111111";

    @Mock
    private NotificationClient notificationClient;
    @Captor
    private ArgumentCaptor<NotificationRequestDto> requestCaptor;
    @InjectMocks
    private VendorNotifier notifier;

    @Test
    void applicationIsAnnouncedToAdminsInApp() {
        when(notificationClient.send(requestCaptor.capture())).thenReturn(Mono.empty());

        StepVerifier.create(notifier.applicationReceived(vendor(VendorStatus.PENDING)))
                .expectComplete()
                .verify(TIMEOUT);

        NotificationRequestDto request = requestCaptor.getValue();
        assertThat(request.recipientType()).isEqualTo(RecipientType.ADMINS);
        assertThat(request.recipientId()).isNull();
        assertThat(request.type()).isEqualTo(NotificationType.VENDOR_APPLICATION_RECEIVED);
        assertThat(request.channels()).containsExactly(NotificationChannel.IN_APP);
        assertThat(request.referenceType()).isEqualTo("VENDOR");
        assertThat(request.referenceId()).isEqualTo(VENDOR_ID);
    }

    @Test
    void suspensionIsSentToOwnerWithReason() {
        when(notificationClient.send(requestCaptor.capture())).thenReturn(Mono.empty());

        StepVerifier.create(notifier.suspended(vendor(VendorStatus.SUSPENDED)))
                .expectComplete()
                .verify(TIMEOUT);

        NotificationRequestDto request = requestCaptor.getValue();
        assertThat(request.recipientType()).isEqualTo(RecipientType.USER);
        assertThat(request.recipientId()).isEqualTo(OWNER_ID);
        assertThat(request.type()).isEqualTo(NotificationType.VENDOR_SUSPENDED);
        assertThat(request.message()).contains("Counterfeit complaints");
        assertThat(request.channels()).containsExactly(NotificationChannel.IN_APP, NotificationChannel.EMAIL);
    }

    @Test
    void reactivationUsesApprovedTypeWithActiveAgainTitle() {
        when(notificationClient.send(requestCaptor.capture())).thenReturn(Mono.empty());

        StepVerifier.create(notifier.reactivated(vendor(VendorStatus.APPROVED)))
                .expectComplete()
                .verify(TIMEOUT);

        assertThat(requestCaptor.getValue().type()).isEqualTo(NotificationType.VENDOR_APPROVED);
        assertThat(requestCaptor.getValue().title()).isEqualTo("Your store is active again");
    }

    @Test
    void notificationFailureNeverFailsTheCaller() {
        when(notificationClient.send(any()))
                .thenReturn(Mono.error(new DownstreamUnavailableException(NotificationClient.SERVICE_NAME, null)));

        StepVerifier.create(notifier.approved(vendor(VendorStatus.APPROVED)))
                .expectComplete()
                .verify(TIMEOUT);
        verify(notificationClient).send(any());
    }

    private static Vendor vendor(VendorStatus status) {
        return VendorFixtures.vendor(VENDOR_ID, OWNER_ID, "Kaveri Handlooms", "kaveri-handlooms", status);
    }
}
