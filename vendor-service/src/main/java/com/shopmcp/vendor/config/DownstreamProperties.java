package com.shopmcp.vendor.config;

import com.shopmcp.vendor.client.DownstreamGuard;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.downstream")
public record DownstreamProperties(Duration timeout) {

    public DownstreamProperties {
        timeout = timeout == null ? DownstreamGuard.DEFAULT_TIMEOUT : timeout;
    }
}
