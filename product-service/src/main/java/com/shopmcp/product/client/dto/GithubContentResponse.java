package com.shopmcp.product.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record GithubContentResponse(Content content, Commit commit) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Content(String name, String path, String sha, Long size,
                          @JsonProperty("download_url") String downloadUrl) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Commit(String sha) {
    }
}
