package com.shopmcp.product.service;

import com.shopmcp.product.entity.ImageType;

public record ValidatedImage(ImageType type, byte[] bytes) {

    public ValidatedImage {
        bytes = bytes.clone();
    }

    @Override
    public byte[] bytes() {
        return bytes.clone();
    }

    public int size() {
        return bytes.length;
    }
}
