package com.shopmcp.gateway.config;

public final class ApiDocsRoutes {

    public static final String SERVICE_API_DOCS_PATH = "/v3/api-docs";
    public static final String[] PUBLIC_PATHS = {"/swagger-ui.html", "/swagger-ui/**", "/webjars/**",
            "/v3/api-docs/**", "/docs/*/v3/api-docs"};
    private static final String DOCS_PREFIX = "/docs/";
    private static final String ROUTE_SUFFIX = "-api-docs";

    private ApiDocsRoutes() {
    }

    public static String docsPath(String service) {
        return DOCS_PREFIX + service + SERVICE_API_DOCS_PATH;
    }

    public static String routeId(String service) {
        return service + ROUTE_SUFFIX;
    }
}
