package com.shopmcp.user.controller;

import com.shopmcp.user.client.InternalClientConfig;
import com.shopmcp.user.config.WebSupportConfig;
import com.shopmcp.user.security.GatewayHeaders;
import com.shopmcp.user.security.SecurityConfig;
import com.shopmcp.user.security.SecuritySupportConfig;
import com.shopmcp.user.service.AddressService;
import com.shopmcp.user.service.AuthService;
import com.shopmcp.user.service.InternalUserService;
import com.shopmcp.user.service.RoleAssignmentService;
import com.shopmcp.user.service.RoleService;
import com.shopmcp.user.service.UserManagementService;
import com.shopmcp.user.service.UserProfileService;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

@WebFluxTest
@Import({SecurityConfig.class, WebSupportConfig.class, SecuritySupportConfig.class, InternalClientConfig.class})
abstract class ControllerTestSupport {

    static final String PROBLEM_CODE = "$.code";

    @Autowired
    protected WebTestClient webTestClient;
    @MockitoBean
    protected AuthService authService;
    @MockitoBean
    protected UserProfileService userProfileService;
    @MockitoBean
    protected AddressService addressService;
    @MockitoBean
    protected UserManagementService userManagementService;
    @MockitoBean
    protected RoleAssignmentService roleAssignmentService;
    @MockitoBean
    protected RoleService roleService;
    @MockitoBean
    protected InternalUserService internalUserService;

    WebTestClient as(Consumer<HttpHeaders> caller) {
        return webTestClient.mutate().defaultHeaders(caller).build();
    }

    static Consumer<HttpHeaders> gateway(String... permissions) {
        return headers -> headers.set(GatewayHeaders.USER_PERMISSIONS, String.join(",", permissions));
    }
}
