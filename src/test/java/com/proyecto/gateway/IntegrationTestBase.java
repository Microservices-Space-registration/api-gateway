package com.proyecto.gateway;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Contexto completo con una clave pública de prueba; todas las subclases comparten el mismo contexto. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class IntegrationTestBase {

    @DynamicPropertySource
    static void clavePublicaDePrueba(DynamicPropertyRegistry registry) {
        registry.add("jwt.public-key-file", () -> TestKeys.writePublicKey(TestKeys.VALID).toString());
    }
}
