package com.shopmcp.inventory.service;

import static com.shopmcp.inventory.support.Fixtures.PRODUCT_A;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_B;
import static com.shopmcp.inventory.support.Fixtures.item;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.inventory.client.NotificationClient;
import com.shopmcp.inventory.client.dto.NotificationRequestDto;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class LowStockServiceTest {

    @Mock
    private NotificationClient notificationClient;

    private LowStockService service;

    @BeforeEach
    void setUp() {
        service = new LowStockService(notificationClient);
    }

    @Test
    void firstDipBelowTheThresholdIsAlerted() {
        LowStockEvaluation evaluation = service.evaluate(item(PRODUCT_A, 5, 0, 5, false));

        assertThat(evaluation.alertDue()).isTrue();
        assertThat(evaluation.item().lowStockNotified()).isTrue();
    }

    @Test
    void repeatedDipIsNotAlertedAgain() {
        LowStockEvaluation evaluation = service.evaluate(item(PRODUCT_A, 2, 0, 5, true));

        assertThat(evaluation.alertDue()).isFalse();
        assertThat(evaluation.item().lowStockNotified()).isTrue();
    }

    @Test
    void recoveryResetsTheFlag() {
        assertThat(service.evaluate(item(PRODUCT_A, 6, 0, 5, true)).item().lowStockNotified()).isFalse();
        assertThat(service.resetIfRecovered(item(PRODUCT_A, 6, 0, 5, true)).lowStockNotified()).isFalse();
        assertThat(service.resetIfRecovered(item(PRODUCT_A, 5, 0, 5, true)).lowStockNotified()).isTrue();
    }

    @Test
    void notificationFailuresNeverFailTheCaller() {
        when(notificationClient.send(any())).thenReturn(Mono.error(new IllegalStateException("down")));

        StepVerifier.create(service.notifyVendors(List.of(item(PRODUCT_A, 1, 0, 5, true),
                        item(PRODUCT_B, 0, 0, 5, true))))
                .verifyComplete();

        verify(notificationClient, times(2)).send(any());
    }

    @Test
    void notificationFollowsTheContract() {
        NotificationRequestDto notification = LowStockService.toNotification(item(PRODUCT_A, 3, 0, 5, true));

        assertThat(notification.recipientType()).isEqualTo("VENDOR");
        assertThat(notification.type()).isEqualTo("LOW_STOCK");
        assertThat(notification.title()).isEqualTo("Low stock alert");
        assertThat(notification.channels()).containsExactly("IN_APP", "EMAIL");
        assertThat(notification.referenceType()).isEqualTo("PRODUCT");
        assertThat(notification.referenceId()).isEqualTo(PRODUCT_A);
        assertThat(notification.message()).contains("Only 3 unit(s) left", "threshold 5");
    }
}
