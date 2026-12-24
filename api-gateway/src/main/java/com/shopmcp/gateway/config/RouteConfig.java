package com.shopmcp.gateway.config;

import java.time.Duration;
import java.util.Map;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.Buildable;
import org.springframework.cloud.gateway.route.builder.GatewayFilterSpec;
import org.springframework.cloud.gateway.route.builder.PredicateSpec;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.cloud.gateway.route.builder.UriSpec;
import org.springframework.cloud.gateway.support.RouteMetadataUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.util.unit.DataSize;

@Configuration(proxyBeanMethods = false)
public class RouteConfig {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration IMAGE_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration ORDER_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration WRITE_TIMEOUT = Duration.ofSeconds(15);
    private static final long CONNECT_TIMEOUT_MILLIS = 1_000;
    private static final DataSize MAX_IMAGE_REQUEST_SIZE = DataSize.ofMegabytes(3);
    private static final int GET_RETRIES = 2;

    @Bean
    RouteLocator shopRoutes(RouteLocatorBuilder builder, GatewayProperties properties) {
        GatewayProperties.ServiceUrls urls = properties.services();
        RouteLocatorBuilder.Builder routes = builder.routes()
                .route("users", route -> standard(route.path("/api/users", "/api/users/**", "/api/roles",
                        "/api/roles/**", "/api/permissions")
                        .filters(filters -> protect(filters, "user-service")), urls.userService(), WRITE_TIMEOUT))
                .route("vendors", route -> standard(route.path("/api/vendors", "/api/vendors/**")
                        .filters(filters -> protect(filters, "vendor-service")), urls.vendorService(), WRITE_TIMEOUT))
                .route("product-images", route -> standard(route.path("/api/products/*/images", "/api/products/*/images/**")
                        .filters(filters -> protect(filters, "product-service")
                                .setRequestSize(MAX_IMAGE_REQUEST_SIZE)), urls.productService(), IMAGE_TIMEOUT))
                .route("products", route -> standard(route.path("/api/products", "/api/products/**",
                        "/api/categories", "/api/categories/**", "/api/reviews", "/api/reviews/**", "/api/wishlist",
                        "/api/wishlist/**")
                        .filters(filters -> protect(filters, "product-service")), urls.productService(), WRITE_TIMEOUT))
                .route("inventory", route -> standard(route.path("/api/inventory", "/api/inventory/**")
                        .filters(filters -> protect(filters, "inventory-service")), urls.inventoryService(),
                        WRITE_TIMEOUT))
                .route("cart", route -> standard(route.path("/api/cart/**")
                        .filters(filters -> protect(filters, "cart-service")), urls.cartService(), WRITE_TIMEOUT))
                .route("orders", route -> standard(route.path("/api/orders", "/api/orders/**",
                        "/api/fulfilments", "/api/fulfilments/**", "/api/dashboard/**", "/api/returns", "/api/returns/**",
                        "/api/coupons", "/api/coupons/**", "/api/payouts", "/api/payouts/**", "/api/support/**")
                        .filters(filters -> protect(filters, "order-service")), urls.orderService(), ORDER_TIMEOUT))
                .route("payments", route -> standard(route.path("/api/payments", "/api/payments/**")
                        .filters(filters -> protect(filters, "payment-service")), urls.paymentService(),
                        DEFAULT_TIMEOUT))
                .route("notifications", route -> standard(route.path("/api/notifications/**")
                        .filters(filters -> protect(filters, "notification-service")), urls.notificationService(),
                        DEFAULT_TIMEOUT));
        serviceApiDocs(urls).forEach((service, uri) ->
                routes.route(ApiDocsRoutes.routeId(service), route -> apiDocs(route, service, uri)));
        return routes.build();
    }

    private static Buildable<Route> standard(UriSpec spec, String uri, Duration timeout) {
        return spec.metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, timeout.toMillis())
                .metadata(RouteMetadataUtils.CONNECT_TIMEOUT_ATTR, CONNECT_TIMEOUT_MILLIS)
                .uri(uri);
    }

    private static Map<String, String> serviceApiDocs(GatewayProperties.ServiceUrls urls) {
        return Map.of("user-service", urls.userService(), "vendor-service", urls.vendorService(),
                "product-service", urls.productService(), "inventory-service", urls.inventoryService(),
                "cart-service", urls.cartService(), "order-service", urls.orderService(),
                "payment-service", urls.paymentService(), "notification-service", urls.notificationService());
    }

    private static Buildable<Route> apiDocs(PredicateSpec route, String service, String uri) {
        return standard(route.path(ApiDocsRoutes.docsPath(service))
                .filters(filters -> filters.setPath(ApiDocsRoutes.SERVICE_API_DOCS_PATH).preserveHostHeader()),
                uri, DEFAULT_TIMEOUT);
    }

    private static GatewayFilterSpec protect(GatewayFilterSpec filters, String service) {
        return filters
                .circuitBreaker(config -> config.setName(service).setFallbackUri("forward:/fallback/" + service))
                .retry(config -> config.setRetries(GET_RETRIES)
                        .setMethods(HttpMethod.GET)
                        .setStatuses(HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE,
                                HttpStatus.GATEWAY_TIMEOUT));
    }
}
