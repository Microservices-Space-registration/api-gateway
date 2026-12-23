package com.proyecto.gateway;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RoutesTest extends IntegrationTestBase {

    @Autowired
    RouteLocator routes;

    private List<String> routeIdsMatching(String path) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
        return routes.getRoutes()
                .filterWhen(route -> Mono.from(route.getPredicate().apply(exchange)))
                .map(Route::getId)
                .collectList().block();
    }

    @Test
    void existenLasCuatroRutasConLosNombresDeServicioDeCompose() {
        var uris = routes.getRoutes().filter(r -> !r.getId().startsWith("docs-"))
                .collectMap(Route::getId, r -> r.getUri().toString()).block();

        assertThat(uris).containsOnly(
                java.util.Map.entry("auth-service", "http://auth-service:8081"),
                java.util.Map.entry("resource-service", "http://resource-service:8082"),
                java.util.Map.entry("booking-service", "http://booking-service:8083"),
                java.util.Map.entry("notification-service", "http://notification-service:8084"));
    }

    @Test
    void US_GW_02_cadaServicioTieneSuRutaDeDocumentoApuntandoAlMismoServicio() {
        var all = routes.getRoutes().collectMap(Route::getId, r -> r.getUri().toString()).block();

        assertThat(all).containsEntry("docs-auth", "http://auth-service:8081")
                .containsEntry("docs-resources", "http://resource-service:8082")
                .containsEntry("docs-bookings", "http://booking-service:8083")
                .containsEntry("docs-notifications", "http://notification-service:8084");
    }

    @ParameterizedTest
    @CsvSource({"/docs/auth/v3/api-docs, docs-auth", "/docs/resources/v3/api-docs, docs-resources",
            "/docs/bookings/v3/api-docs, docs-bookings", "/docs/notifications/v3/api-docs, docs-notifications"})
    void US_GW_02_lasRutasDeDocumentosSonExactas(String path, String expected) {
        assertThat(routeIdsMatching(path)).containsExactly(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "/api/auth/login,                    auth-service",
            "/api/auth/users/1/role,             auth-service",
            "/api/resources,                     resource-service",
            "/api/resources/abc/availability,    resource-service",
            "/api/bookings/42/pay,               booking-service",
            "/api/notifications,                 notification-service"
    })
    void cadaPrefijoSeEnrutaAUnSoloServicio(String path, String expected) {
        assertThat(routeIdsMatching(path)).containsExactly(expected);
    }

    @ParameterizedTest
    @CsvSource({"/api/unknown", "/api", "/auth/login", "/bookings", "/api/authx/login", "/"})
    void rutasQueNoPertenecenAUnServicio_noCoincidenConNinguna(String path) {
        assertThat(routeIdsMatching(path)).isEmpty();
    }
}
