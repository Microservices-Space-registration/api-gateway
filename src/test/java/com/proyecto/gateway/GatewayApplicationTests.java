package com.proyecto.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class GatewayApplicationTests extends IntegrationTestBase {

    @Autowired
    WebTestClient client;

    @Test
    void healthEsPublicoYReportaUp() {
        client.get().uri("/actuator/health").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void otrosEndpointsDeActuatorNoSeExponen() {
        client.get().uri("/actuator/env").exchange().expectStatus().isNotFound();
    }

    @Test
    void rutaProtegidaSinToken_responde401ConProblemJson() {
        client.get().uri("/api/bookings/1").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith("application/problem+json")
                .expectBody().jsonPath("$.status").isEqualTo(401);
    }
}
