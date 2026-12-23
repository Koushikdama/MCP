package com.shopmcp.product.service;

import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.entity.ImageType;
import com.shopmcp.product.exception.ImageTooLargeException;
import com.shopmcp.product.exception.InvalidImageException;
import java.util.Optional;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Component
public class ImageValidator {

    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 0x50, 0x4E, 0x47};
    private static final byte[] RIFF_MAGIC = {0x52, 0x49, 0x46, 0x46};
    private static final byte[] WEBP_MAGIC = {0x57, 0x45, 0x42, 0x50};
    private static final int WEBP_MAGIC_OFFSET = 8;
    private static final String EMPTY_FILE = "The uploaded file is empty.";
    private static final String UNSUPPORTED_TYPE = "Only JPEG, PNG and WEBP images are supported.";

    private final long maxSizeBytes;

    public ImageValidator(ProductProperties properties) {
        this.maxSizeBytes = properties.images().maxSizeBytes();
    }

    public Mono<ValidatedImage> readAndValidate(Flux<DataBuffer> content) {
        return DataBufferUtils.join(content, Math.toIntExact(maxSizeBytes))
                .map(ImageValidator::toBytes)
                .onErrorMap(DataBufferLimitException.class, error -> new ImageTooLargeException(maxSizeBytes))
                .filter(bytes -> bytes.length > 0)
                .switchIfEmpty(Mono.error(() -> new InvalidImageException(EMPTY_FILE)))
                .map(bytes -> new ValidatedImage(detectType(bytes)
                        .orElseThrow(() -> new InvalidImageException(UNSUPPORTED_TYPE)), bytes));
    }

    public Optional<ImageType> detectType(byte[] head) {
        if (startsWith(head, JPEG_MAGIC, 0)) {
            return Optional.of(ImageType.JPEG);
        }
        if (startsWith(head, PNG_MAGIC, 0)) {
            return Optional.of(ImageType.PNG);
        }
        if (startsWith(head, RIFF_MAGIC, 0) && startsWith(head, WEBP_MAGIC, WEBP_MAGIC_OFFSET)) {
            return Optional.of(ImageType.WEBP);
        }
        return Optional.empty();
    }

    private static boolean startsWith(byte[] data, byte[] magic, int offset) {
        if (data.length < offset + magic.length) {
            return false;
        }
        for (int index = 0; index < magic.length; index++) {
            if (data[offset + index] != magic[index]) {
                return false;
            }
        }
        return true;
    }

    private static byte[] toBytes(DataBuffer buffer) {
        try {
            byte[] bytes = new byte[buffer.readableByteCount()];
            buffer.read(bytes);
            return bytes;
        } finally {
            DataBufferUtils.release(buffer);
        }
    }
}
