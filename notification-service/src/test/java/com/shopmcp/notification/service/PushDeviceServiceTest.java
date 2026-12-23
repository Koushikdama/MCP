package com.shopmcp.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.notification.config.PushProperties;
import com.shopmcp.notification.dto.request.RegisterDeviceRequest;
import com.shopmcp.notification.dto.response.PushDeviceResponse;
import com.shopmcp.notification.entity.PushDevice;
import com.shopmcp.notification.entity.PushPlatform;
import com.shopmcp.notification.exception.PushDeviceNotFoundException;
import com.shopmcp.notification.repository.PushDeviceRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class PushDeviceServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:16:03Z");
    private static final Instant EARLIER = Instant.parse("2026-09-01T08:00:00Z");
    private static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String OTHER_USER_ID = "9b1d3c5e-2f4a-4b6c-8d7e-1a2b3c4d5e6f";
    private static final String TOKEN = "fcm-token:APA91b-phone_1";
    private static final int MAX_DEVICES = 2;

    private PushDeviceRepository repository;
    private PushDeviceService service;

    @BeforeEach
    void setUp() {
        repository = mock(PushDeviceRepository.class);
        when(repository.save(any(PushDevice.class))).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        when(repository.deleteByIds(anyList()))
                .thenAnswer(invocation -> Mono.just(invocation.<List<?>>getArgument(0).size()));
        service = new PushDeviceService(repository, new PushProperties("mock", MAX_DEVICES, 60, 4),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void newTokenIsCreatedForTheCaller() {
        when(repository.findById(PushDevice.idFor(TOKEN))).thenReturn(Mono.empty());
        when(repository.findByUserId(USER_ID)).thenReturn(Flux.empty());

        StepVerifier.create(service.register(USER_ID, new RegisterDeviceRequest(TOKEN, PushPlatform.ANDROID)))
                .assertNext(registration -> {
                    assertThat(registration.created()).isTrue();
                    assertThat(registration.device().id()).isEqualTo(PushDevice.idFor(TOKEN)).hasSize(64);
                    assertThat(registration.device().platform()).isEqualTo(PushPlatform.ANDROID);
                    assertThat(registration.device().createdAt()).isEqualTo(NOW);
                })
                .verifyComplete();

        PushDevice saved = savedDevice();
        assertThat(saved.userId()).isEqualTo(USER_ID);
        assertThat(saved.token()).isEqualTo(TOKEN);
    }

    @Test
    void knownTokenOfTheCallerIsRefreshed() {
        PushDevice existing = new PushDevice(PushDevice.idFor(TOKEN), USER_ID, TOKEN, PushPlatform.ANDROID, EARLIER,
                EARLIER);
        when(repository.findById(existing.id())).thenReturn(Mono.just(existing));
        when(repository.findByUserId(USER_ID)).thenReturn(Flux.empty());

        StepVerifier.create(service.register(USER_ID, new RegisterDeviceRequest(TOKEN, PushPlatform.ANDROID)))
                .assertNext(registration -> {
                    assertThat(registration.created()).isFalse();
                    assertThat(registration.device().createdAt()).isEqualTo(EARLIER);
                    assertThat(registration.device().lastSeenAt()).isEqualTo(NOW);
                })
                .verifyComplete();
    }

    @Test
    void tokenOfAnotherUserMovesToTheCaller() {
        PushDevice existing = new PushDevice(PushDevice.idFor(TOKEN), OTHER_USER_ID, TOKEN, PushPlatform.WEB, EARLIER,
                EARLIER);
        when(repository.findById(existing.id())).thenReturn(Mono.just(existing));
        when(repository.findByUserId(USER_ID)).thenReturn(Flux.empty());

        StepVerifier.create(service.register(USER_ID, new RegisterDeviceRequest(TOKEN, PushPlatform.WEB)))
                .assertNext(registration -> {
                    assertThat(registration.created()).isTrue();
                    assertThat(registration.device().createdAt()).isEqualTo(NOW);
                })
                .verifyComplete();

        assertThat(savedDevice().userId()).isEqualTo(USER_ID);
    }

    @Test
    void oldestDevicesBeyondTheLimitAreRemoved() {
        when(repository.findById(PushDevice.idFor(TOKEN))).thenReturn(Mono.empty());
        when(repository.findByUserId(USER_ID)).thenReturn(Flux.just(
                PushDevice.create(USER_ID, TOKEN, PushPlatform.ANDROID, NOW),
                PushDevice.create(USER_ID, "token-b", PushPlatform.IOS, EARLIER.plusSeconds(2)),
                PushDevice.create(USER_ID, "token-c", PushPlatform.WEB, EARLIER.plusSeconds(1)),
                PushDevice.create(USER_ID, "token-d", PushPlatform.WEB, EARLIER)));

        StepVerifier.create(service.register(USER_ID, new RegisterDeviceRequest(TOKEN, PushPlatform.ANDROID)))
                .expectNextCount(1)
                .verifyComplete();

        verify(repository).deleteByIds(List.of(PushDevice.idFor("token-c"), PushDevice.idFor("token-d")));
    }

    @Test
    void listReturnsTheCallersDevicesWithoutTokens() {
        when(repository.findByUserId(USER_ID)).thenReturn(Flux.just(
                PushDevice.create(USER_ID, TOKEN, PushPlatform.ANDROID, NOW)));

        StepVerifier.create(service.list(USER_ID))
                .assertNext(devices -> assertThat(devices).containsExactly(
                        new PushDeviceResponse(PushDevice.idFor(TOKEN), PushPlatform.ANDROID, NOW, NOW)))
                .verifyComplete();
    }

    @Test
    void removingAnUnknownOrForeignDeviceIsNotFound() {
        String deviceId = PushDevice.idFor(TOKEN);
        when(repository.deleteOwned(deviceId, USER_ID)).thenReturn(Mono.just(false));

        StepVerifier.create(service.remove(USER_ID, deviceId))
                .expectError(PushDeviceNotFoundException.class)
                .verify();
    }

    @Test
    void removingOwnDeviceCompletes() {
        String deviceId = PushDevice.idFor(TOKEN);
        when(repository.deleteOwned(deviceId, USER_ID)).thenReturn(Mono.just(true));

        StepVerifier.create(service.remove(USER_ID, deviceId)).verifyComplete();
    }

    private PushDevice savedDevice() {
        ArgumentCaptor<PushDevice> captor = ArgumentCaptor.forClass(PushDevice.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }
}
