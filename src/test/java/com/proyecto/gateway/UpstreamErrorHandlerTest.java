package com.proyecto.gateway;

import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.netty.handler.timeout.ReadTimeoutException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.UnknownHostException;
import java.nio.channels.UnresolvedAddressException;
import java.util.Date;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UpstreamErrorHandlerTest {

    /** Reglas puras: qué excepción corresponde a qué estado. */
    @Nested
    class Clasificacion {

        @Test
        void conexionRechazadaODnsFallido_503() {
            assertThat(UpstreamErrorHandler.statusFor(new ConnectException("refused"))).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(UpstreamErrorHandler.statusFor(new UnknownHostException("resource-service"))).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(UpstreamErrorHandler.statusFor(new UnresolvedAddressException())).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }

        @Test
        void tiempoAgotado_504() {
            assertThat(UpstreamErrorHandler.statusFor(new TimeoutException())).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
            assertThat(UpstreamErrorHandler.statusFor(ReadTimeoutException.INSTANCE)).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        }

        @Test
        void seBuscaEnLaCadenaDeCausas() {
            Throwable wrapped = new RuntimeException("x", new IllegalStateException("y", new ConnectException("z")));
            assertThat(UpstreamErrorHandler.statusFor(wrapped)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }

        @Test
        void rutaInexistenteYEstadosDelGateway_seConservan() {
            assertThat(UpstreamErrorHandler.statusFor(new ResponseStatusException(HttpStatus.NOT_FOUND))).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(UpstreamErrorHandler.statusFor(new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT))).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        }

        @Test
        void otrosErrores_sinManejoEspecial() {
            assertThat(UpstreamErrorHandler.statusFor(new IllegalStateException("bug"))).isNull();
            assertThat(UpstreamErrorHandler.statusFor(new ResponseStatusException(HttpStatus.BAD_REQUEST))).isNull();
        }

        @Test
        void causasCiclicas_noCuelganElHilo() {
            RuntimeException a = new RuntimeException("a");
            RuntimeException b = new RuntimeException("b", a);
            a.initCause(b);
            assertThat(UpstreamErrorHandler.statusFor(a)).isNull();
        }

        @Test
        void errorSinManejoEspecial_sePasaAlManejadorPorDefecto() {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/x"));
            var error = new IllegalStateException("bug");

            assertThatThrownBy(() -> new UpstreamErrorHandler().handle(exchange, error).block()).isSameAs(error);
        }

        @Test
        void conLaRespuestaYaEnviada_noSeIntentaEscribirDeNuevo() {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/x"));
            exchange.getResponse().setComplete().block();
            var error = new ConnectException("tarde");

            // block() envuelve las excepciones comprobadas; lo importante es que el error se propaga y no se escribe nada.
            assertThatThrownBy(() -> new UpstreamErrorHandler().handle(exchange, error).block()).hasCause(error);
            assertThat(exchange.getResponse().getBodyAsString().block()).isNullOrEmpty();
        }

        @Test
        void elCuerpoEsProblemJsonSinFiltrarElMensajeDeLaExcepcion() {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/x"));

            new UpstreamErrorHandler().handle(exchange, new UnknownHostException("resource-service.interno:8082")).block();

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
            String body = exchange.getResponse().getBodyAsString().block();
            assertThat(body).contains("\"status\":503", "\"title\":\"Service Unavailable\"").doesNotContain("interno", "8082");
        }
    }

    /** Con el contexto completo: un servicio real caído y otro lento. */
    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    class ConServiciosRotos {

        private static final int DEAD_PORT = freePort();
        private static final HttpServer SLOW = slowServer();

        @DynamicPropertySource
        static void propiedades(DynamicPropertyRegistry registry) {
            registry.add("jwt.public-key-file", () -> TestKeys.writePublicKey(TestKeys.VALID).toString());
            registry.add("AUTH_SERVICE_URL", () -> "http://localhost:" + DEAD_PORT);          // nadie escucha
            registry.add("RESOURCE_SERVICE_URL", () -> "http://localhost:" + SLOW.getAddress().getPort()); // tarda 3 s
            registry.add("BOOKING_SERVICE_URL", () -> "http://servicio-que-no-existe.invalid:8083"); // DNS falla
            registry.add("spring.cloud.gateway.httpclient.response-timeout", () -> "500ms");
        }

        @AfterAll
        static void cerrar() {
            SLOW.stop(0);
        }

        @Autowired
        WebTestClient client;

        private static String token() {
            return Jwts.builder().subject("7d1f2c4e-1111-4222-8333-944455556666").claim("role", "USER")
                    .expiration(new Date(System.currentTimeMillis() + 900_000))
                    .signWith(TestKeys.VALID.getPrivate(), Jwts.SIG.RS256).compact();
        }

        @Test
        void servicioCaido_503ProblemJson() {
            client.post().uri("/api/auth/login").exchange()
                    .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                    .expectBody().jsonPath("$.status").isEqualTo(503)
                    .jsonPath("$.detail").value(d -> assertThat(d.toString()).doesNotContain("localhost", String.valueOf(DEAD_PORT)));
        }

        @Test
        void servicioConDnsRoto_503() {
            client.get().uri("/api/bookings/1").header("Authorization", "Bearer " + token()).exchange()
                    .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }

        @Test
        void servicioLento_504ProblemJson() {
            client.get().uri("/api/resources/spaces").header("Authorization", "Bearer " + token()).exchange()
                    .expectStatus().isEqualTo(HttpStatus.GATEWAY_TIMEOUT)
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                    .expectBody().jsonPath("$.status").isEqualTo(504);
        }

        @Test
        void rutaInexistente_404ProblemJson() {
            client.get().uri("/api/otra-cosa").header("Authorization", "Bearer " + token()).exchange()
                    .expectStatus().isNotFound()
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                    .expectBody().jsonPath("$.status").isEqualTo(404);
        }

        @Test
        void sinToken_siguiendoSiendo401_aunqueElServicioEsteCaido() {
            client.get().uri("/api/auth/users/1/role").exchange().expectStatus().isUnauthorized();
        }

        private static int freePort() {
            try (ServerSocket socket = new ServerSocket(0)) {
                return socket.getLocalPort();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        private static HttpServer slowServer() {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
                server.createContext("/", exchange -> {
                    try {
                        Thread.sleep(3_000);
                        exchange.sendResponseHeaders(200, -1);
                    } catch (InterruptedException | IOException ignored) {
                        // el gateway ya cerró la conexión por timeout
                    } finally {
                        exchange.close();
                    }
                });
                server.start();
                return server;
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
