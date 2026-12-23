package com.proyecto.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * US-GW-02: {@code /docs/<servicio>/v3/api-docs} devuelve el OpenAPI de cada servicio sin exigir token.
 * Se apaga con {@code DOCS_ENABLED=false} (también el Swagger UI de springdoc).
 */
@Configuration
@ConditionalOnProperty(name = "gateway.docs.enabled", havingValue = "true", matchIfMissing = true)
class DocsConfig {

    /** Documentos publicados: coinciden con las entradas de springdoc.swagger-ui.urls de application.yml. */
    static final List<String> SERVICES = List.of("auth", "resources", "bookings", "notifications");

    @Bean
    RouteLocator docsRoutes(RouteLocatorBuilder builder, GatewayProperties props, ObjectMapper mapper) {
        OpenApiRewriter rewriter = new OpenApiRewriter(mapper, JwtAuthFilter.PUBLIC_PATHS);
        var routes = builder.routes();
        for (String service : SERVICES) {
            routes.route("docs-" + service, r -> r.path(docsPath(service))
                    .filters(f -> f.setPath("/v3/api-docs")
                            .modifyResponseBody(String.class, String.class, (exchange, body) -> Mono.just(rewriter.rewrite(body))))
                    .uri(props.services().get(service)));
        }
        return routes.build();
    }

    static String docsPath(String service) {
        return "/docs/" + service + "/v3/api-docs";
    }
}
