package com.shopmcp.user.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.rules")
public record UserRulesProperties(int maxAddressesPerUser, int customRoleLimit) {
}
