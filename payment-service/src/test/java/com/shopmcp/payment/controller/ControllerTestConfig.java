package com.shopmcp.payment.controller;

import com.shopmcp.payment.client.InternalClientConfig;
import com.shopmcp.payment.config.WebSupportConfig;
import com.shopmcp.payment.security.SecurityConfig;
import com.shopmcp.payment.security.SecuritySupportConfig;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration(proxyBeanMethods = false)
@Import({WebSupportConfig.class, SecuritySupportConfig.class, InternalClientConfig.class, SecurityConfig.class})
public class ControllerTestConfig {
}
