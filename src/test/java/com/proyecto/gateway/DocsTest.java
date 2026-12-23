package com.proyecto.gateway;

import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

/** US-GW-02 con el contexto completo y servicios falsos reales (HTTP de verdad). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DocsTest {

    private static final String AUTH_DOC = """
            {"openapi":"3.0.1","info":{"title":"auth","version":"1"},
             "servers":[{"url":"http://auth-service:8081"}],
             "paths":{"/auth/register":{"post":{"summary":"Registrarme","responses":{"201":{"description":"ok"}}}},
                      "/auth/users/{id}/role":{"put":{"summary":"Rol","responses":{"200":{"description":"ok"}}}}}}
            """;

    private static final HttpServer AUTH = fake("/v3/api-docs", 200, "application/json", AUTH_DOC);
    private static final HttpServer RESOURCES = fake("/v3/api-docs", 200, "application/json",
            "{\"openapi\":\"3.0.1\",\"info\":{\"title\":\"resources\",\"version\":\"1\"},\"paths\":{}}");
    private static final HttpServer BOOKINGS = fake("/v3/api-docs", 200, "application/json", "{\"error\":\"no es openapi\"}");
    private static final int DEAD_PORT = freePort();

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("jwt.public-key-file", () -> TestKeys.writePublicKey(TestKeys.VALID).toString());
        registry.add("gateway.services.auth", () -> "http://localhost:" + AUTH.getAddress().getPort());
        registry.add("gateway.services.resources", () -> "http://localhost:" + RESOURCES.getAddress().getPort());
        registry.add("gateway.services.bookings", () -> "http://localhost:" + BOOKINGS.getAddress().getPort());
        registry.add("gateway.services.notifications", () -> "http://localhost:" + DEAD_PORT); // CA-4: caído
    }

    @AfterAll
    static void cerrar() {
        AUTH.stop(0);
        RESOURCES.stop(0);
        BOOKINGS.stop(0);
    }

    @Autowired
    WebTestClient client;

    private static String token() {
        return Jwts.builder().subject("7d1f2c4e-1111-4222-8333-944455556666").claim("role", "USER")
                .expiration(new Date(System.currentTimeMillis() + 900_000))
                .signWith(TestKeys.VALID.getPrivate(), Jwts.SIG.RS256).compact();
    }

    // ---- CA-1: un solo Swagger UI ------------------------------------------------------------

    @Test
    void CA1_swaggerUiHtmlRedirigeAlUiSinExigirToken() {
        client.get().uri("/swagger-ui.html").exchange()
                .expectStatus().is3xxRedirection()
                .expectHeader().location("/webjars/swagger-ui/index.html");
    }

    @Test
    void CA1_elUiYSusRecursosEstanDisponiblesSinToken() {
        client.get().uri("/webjars/swagger-ui/index.html").exchange()
                .expectStatus().isOk().expectHeader().contentTypeCompatibleWith(MediaType.TEXT_HTML);
        client.get().uri("/webjars/swagger-ui/swagger-ui.css").exchange().expectStatus().isOk();
        client.get().uri("/webjars/swagger-ui/swagger-ui-bundle.js").exchange().expectStatus().isOk();
        client.get().uri("/webjars/swagger-ui/swagger-initializer.js").exchange().expectStatus().isOk();
    }

    @Test
    void CA1_elUiPuedeElegirEntreLosCuatroServicios() {
        client.get().uri("/v3/api-docs/swagger-config").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.urls.length()").isEqualTo(4)
                .jsonPath("$.urls[?(@.name=='auth')].url").isEqualTo("/docs/auth/v3/api-docs")
                .jsonPath("$.urls[?(@.name=='resources')].url").isEqualTo("/docs/resources/v3/api-docs")
                .jsonPath("$.urls[?(@.name=='bookings')].url").isEqualTo("/docs/bookings/v3/api-docs")
                .jsonPath("$.urls[?(@.name=='notifications')].url").isEqualTo("/docs/notifications/v3/api-docs");
    }

    @Test
    void CA1_lasUrlsDelUiCoincidenConLasRutasDeDocumentos() {
        for (String service : DocsConfig.SERVICES) {
            client.get().uri("/v3/api-docs/swagger-config").exchange().expectBody()
                    .jsonPath("$.urls[?(@.name=='" + service + "')].url").isEqualTo(DocsConfig.docsPath(service));
        }
    }

    // ---- CA-2: documentos enrutados sin token ------------------------------------------------

    @Test
    void CA2_documentoDeUnServicio_200SinToken_conServidorApi() {
        client.get().uri("/docs/auth/v3/api-docs").exchange()
                .expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.info.title").isEqualTo("auth")
                .jsonPath("$.servers.length()").isEqualTo(1)
                .jsonPath("$.servers[0].url").isEqualTo("/api");
    }

    @Test
    void CA3_elDocumentoDeclaraBearerParaQueElUiMuestreAuthorize_yLasPublicasNoLoPiden() {
        client.get().uri("/docs/auth/v3/api-docs").exchange().expectBody()
                .jsonPath("$.components.securitySchemes.bearerAuth.scheme").isEqualTo("bearer")
                .jsonPath("$.security[0].bearerAuth").isArray()
                .jsonPath("$.paths['/auth/register'].post.security").isEmpty()
                .jsonPath("$.paths['/auth/users/{id}/role'].put.security").doesNotExist();
    }

    @Test
    void CA2_cadaServicioTieneSuDocumento() {
        client.get().uri("/docs/resources/v3/api-docs").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.info.title").isEqualTo("resources");
    }

    @Test
    void unDocumentoQueNoEsOpenApi_sePasaTalCual() {
        client.get().uri("/docs/bookings/v3/api-docs").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.error").isEqualTo("no es openapi").jsonPath("$.servers").doesNotExist();
    }

    // ---- CA-4: servicio caído ------------------------------------------------------------------

    @Test
    void CA4_conUnServicioCaido_elSuyoDa503ClaroYLosDemasSiguenDisponibles() {
        client.get().uri("/docs/notifications/v3/api-docs").exchange()
                .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.detail").value(d -> assertThat(d.toString()).doesNotContain("localhost"));
        client.get().uri("/docs/auth/v3/api-docs").exchange().expectStatus().isOk();
        client.get().uri("/docs/resources/v3/api-docs").exchange().expectStatus().isOk();
    }

    // ---- lo que NO es público ------------------------------------------------------------------

    @Test
    void servicioDesconocido_noTieneRuta_404ConOSinToken() {
        client.get().uri("/docs/otro/v3/api-docs").exchange().expectStatus().isNotFound();
        client.get().uri("/docs/otro/v3/api-docs").header("Authorization", "Bearer " + token()).exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void soloLecturaEsPublica_unPostAlDocumentoExigeToken() {
        client.post().uri("/docs/auth/v3/api-docs").exchange().expectStatus().isUnauthorized();
        client.delete().uri("/docs/auth/v3/api-docs").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void laApiSigueProtegida() {
        client.get().uri("/api/bookings/1").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/auth/users/1/role").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void CA2_unDocumentoNoSeEnrutaAOtroServicio_lasRutasSonExactas() {
        client.get().uri("/docs/auth/v3/api-docs/extra").exchange().expectStatus().isNotFound();
    }

    // ---- utilidades ---------------------------------------------------------------------------

    private static HttpServer fake(String path, int status, String contentType, String body) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext(path, exchange -> {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", contentType);
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
