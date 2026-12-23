package com.shopmcp.notification.client;

import com.shopmcp.notification.client.dto.VendorBatchRequestDto;
import com.shopmcp.notification.client.dto.VendorSummaryDto;
import com.shopmcp.notification.config.ServiceUrls;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;

@Component
public class VendorClient {

    public static final String SERVICE_NAME = "vendor-service";
    static final String BATCH_PATH = "/internal/vendors/batch";

    private final WebClient webClient;
    private final DownstreamGuard guard;

    public VendorClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls, DownstreamGuard guard) {
        this.webClient = webClientFactory.create(serviceUrls.vendorService());
        this.guard = guard;
    }

    public Flux<VendorSummaryDto> findByIds(List<String> vendorIds) {
        if (vendorIds.isEmpty()) {
            return Flux.empty();
        }
        Flux<VendorSummaryDto> call = webClient.post()
                .uri(BATCH_PATH)
                .bodyValue(new VendorBatchRequestDto(vendorIds))
                .retrieve()
                .bodyToFlux(VendorSummaryDto.class);
        return guard.readMany(SERVICE_NAME, call);
    }
}
