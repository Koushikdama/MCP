package com.shopmcp.product.client.dto;

public record StoreImageCommand(String path, byte[] content, String commitMessage) {

    public StoreImageCommand {
        content = content.clone();
    }

    @Override
    public byte[] content() {
        return content.clone();
    }
}
