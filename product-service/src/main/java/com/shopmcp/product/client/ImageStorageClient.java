package com.shopmcp.product.client;

import com.shopmcp.product.client.dto.StoreImageCommand;
import com.shopmcp.product.client.dto.StoredImage;
import reactor.core.publisher.Mono;

public interface ImageStorageClient {

    Mono<StoredImage> store(StoreImageCommand command);

    Mono<Void> delete(String path, String sha, String commitMessage);
}
