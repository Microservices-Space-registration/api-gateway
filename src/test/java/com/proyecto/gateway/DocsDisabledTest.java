package com.proyecto.gateway;

import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.Date;

/** CA-5: con DOCS_ENABLED=false no queda Swagger UI ni documentos, ni siquiera para quien tenga token. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "gateway.docs.enabled=false")
class DocsDisabledTest {

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("jwt.public-key-file", () -> TestKeys.writePublicKey(TestKeys.VALID).toString());
    }

    @Autowired
    WebTestClient client;

    private static String token() {
        return Jwts.builder().subject("7d1f2c4e-1111-4222-8333-944455556666").claim("role", "ADMIN")
                .expiration(new Date(System.currentTimeMillis() + 900_000))
                .signWith(TestKeys.VALID.getPrivate(), Jwts.SIG.RS256).compact();
    }

    private static final String[] DOC_PATHS = {"/swagger-ui.html", "/webjars/swagger-ui/index.html",
            "/v3/api-docs/swagger-config", "/v3/api-docs", "/docs/auth/v3/api-docs", "/docs/bookings/v3/api-docs"};

    @Test
    void CA5_sinTokenNoExisteNadaDeDocumentacion() {
        for (String path : DOC_PATHS) {
            client.get().uri(path).exchange().expectStatus().isNotFound();
        }
    }

    @Test
    void CA5_ConTokenTampocoExisteNada() {
        for (String path : DOC_PATHS) {
            client.get().uri(path).header("Authorization", "Bearer " + token()).exchange().expectStatus().isNotFound();
        }
    }

    @Test
    void CA5_laApiSigueFuncionandoYProtegida() {
        client.get().uri("/api/bookings/1").exchange().expectStatus().isUnauthorized();
        client.post().uri("/docs/auth/v3/api-docs").exchange().expectStatus().isNotFound();
    }

    @Test
    void CA5_elHealthDeDockerSigueDisponible() {
        client.get().uri("/actuator/health").exchange().expectStatus().isOk();
    }
}
