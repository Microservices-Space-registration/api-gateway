package com.proyecto.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayApplicationTests {

    @DynamicPropertySource
    static void clavePublicaDePrueba(DynamicPropertyRegistry registry) {
        registry.add("jwt.public-key-file", () -> TestKeys.writePublicKey(TestKeys.VALID).toString());
    }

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
}
