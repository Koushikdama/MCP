package com.shopmcp.product.service;

import org.springframework.core.io.buffer.DataBuffer;
import reactor.core.publisher.Flux;

public record ImageUploadCommand(Flux<DataBuffer> content, String altText) {
}
