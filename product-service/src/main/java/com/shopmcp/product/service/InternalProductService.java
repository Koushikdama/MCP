package com.shopmcp.product.service;

import com.shopmcp.product.dto.request.ProductBatchRequest;
import com.shopmcp.product.dto.response.ProductCountsResponse;
import com.shopmcp.product.dto.response.ProductSnapshotResponse;
import com.shopmcp.product.dto.response.VisibilityUpdateResponse;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.mapper.ProductMapper;
import com.shopmcp.product.repository.ProductRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class InternalProductService {

    private static final Logger log = LoggerFactory.getLogger(InternalProductService.class);

    private final ProductRepository productRepository;
    private final TimeSource timeSource;

    public InternalProductService(ProductRepository productRepository, TimeSource timeSource) {
        this.productRepository = productRepository;
        this.timeSource = timeSource;
    }

    public Flux<ProductSnapshotResponse> findSnapshots(ProductBatchRequest request) {
        List<String> productIds = request.productIds().stream().distinct().toList();
        return productRepository.findAllById(productIds)
                .collectMap(Product::id)
                .flatMapIterable(products -> productIds.stream()
                        .filter(products::containsKey)
                        .map(products::get)
                        .map(ProductMapper::toSnapshot)
                        .toList());
    }

    public Mono<ProductCountsResponse> counts(String vendorId) {
        return Mono.zip(productRepository.countByStatus(vendorId, ProductStatus.ACTIVE),
                        productRepository.countByStatus(vendorId, ProductStatus.INACTIVE))
                .map(counts -> new ProductCountsResponse(counts.getT1() + counts.getT2(), counts.getT1(),
                        counts.getT2()));
    }

    public Mono<VisibilityUpdateResponse> updateVendorVisibility(String vendorId, boolean vendorActive) {
        return productRepository.updateVendorActive(vendorId, vendorActive, timeSource.now())
                .doOnNext(updatedCount -> log.atInfo().setMessage("Vendor visibility changed")
                        .addKeyValue("vendorId", vendorId)
                        .addKeyValue("vendorActive", vendorActive)
                        .addKeyValue("updatedCount", updatedCount)
                        .log())
                .map(VisibilityUpdateResponse::new);
    }
}
