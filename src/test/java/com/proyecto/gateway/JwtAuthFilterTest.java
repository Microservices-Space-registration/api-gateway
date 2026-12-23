package com.proyecto.gateway;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.security.KeyPair;
import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtAuthFilterTest {

    private static final String USER_ID = "7d1f2c4e-1111-4222-8333-944455556666";
    private static final String PROTECTED = "/api/bookings";

    @Mock
    GatewayFilterChain chain;

    JwtAuthFilter filter;

    @BeforeEach
    void setUp() {
        filter = new JwtAuthFilter(TestKeys.VALID.getPublic());
    }

    // ---- helpers ----------------------------------------------------------------------------

    private static Date in(long seconds) {
        return Date.from(Instant.now().plusSeconds(seconds));
    }

    private static String token(KeyPair signer, String sub, Object role, Date exp) {
        var builder = Jwts.builder();
        if (sub != null) builder.subject(sub);
        if (role != null) builder.claim("role", role);
        if (exp != null) builder.expiration(exp);
        return builder.signWith(signer.getPrivate(), Jwts.SIG.RS256).compact();
    }

    private static String tokenWithEmail(Object email) {
        return Jwts.builder().subject(USER_ID).claim("role", "USER").claim("email", email)
                .expiration(in(900)).signWith(TestKeys.VALID.getPrivate(), Jwts.SIG.RS256).compact();
    }

    private static String validToken() {
        return token(TestKeys.VALID, USER_ID, "USER", in(900));
    }

    private static MockServerWebExchange exchange(String path, String authorization, String... extraHeaders) {
        var request = MockServerHttpRequest.get(path);
        if (authorization != null) request.header(HttpHeaders.AUTHORIZATION, authorization);
        for (int i = 0; i < extraHeaders.length; i += 2) request.header(extraHeaders[i], extraHeaders[i + 1]);
        return MockServerWebExchange.from(request);
    }

    /** Ejecuta el filtro; devuelve el exchange que llegó a la cadena (null si el filtro cortó la petición). */
    private ServerWebExchange run(MockServerWebExchange exchange) {
        when(chain.filter(any())).thenReturn(Mono.empty());
        filter.filter(exchange, chain).block();
        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        try {
            verify(chain).filter(captor.capture());
            return captor.getValue();
        } catch (AssertionError notCalled) {
            return null;
        }
    }

    private void assertDenied(MockServerWebExchange exchange) {
        filter.filter(exchange, chain).block();
        verifyNoInteractions(chain);
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"status\":401", "\"title\":\"Unauthorized\"");
    }

    // ---- caminos felices --------------------------------------------------------------------

    @Nested
    class CaminosFelices {

        @Test
        void tokenValido_reenviaConLaIdentidadDelToken() {
            var forwarded = run(exchange(PROTECTED, "Bearer " + validToken()));

            assertThat(forwarded).isNotNull();
            HttpHeaders headers = forwarded.getRequest().getHeaders();
            assertThat(headers.getFirst("X-User-Id")).isEqualTo(USER_ID);
            assertThat(headers.getFirst("X-User-Role")).isEqualTo("USER");
        }

        @Test
        void rolAdmin_seReenvia() {
            String admin = token(TestKeys.VALID, USER_ID, "ADMIN", in(900));

            var forwarded = run(exchange(PROTECTED, "Bearer " + admin));

            assertThat(forwarded.getRequest().getHeaders().getFirst("X-User-Role")).isEqualTo("ADMIN");
        }

        @ParameterizedTest
        @ValueSource(strings = {"Bearer ", "bearer ", "BEARER "})
        void esquemaBearer_noDistingueMayusculas(String scheme) {
            assertThat(run(exchange(PROTECTED, scheme + validToken()))).isNotNull();
        }

        @ParameterizedTest
        @ValueSource(strings = {"/api/auth/login", "/api/auth/register", "/api/auth/refresh", "/api/auth/logout"})
        void rutasPublicas_pasanSinToken(String path) {
            var forwarded = run(exchange(path, null));

            assertThat(forwarded).isNotNull();
            assertThat(forwarded.getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Role");
        }

        @Test
        void rutaPublica_ignoraLaQueryString() {
            assertThat(run(exchange("/api/auth/login?redirect=/x", null))).isNotNull();
        }

        @Test
        void seEjecutaAntesQueCualquierOtroFiltro() {
            assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
        }
    }

    // ---- token ausente o con formato incorrecto ----------------------------------------------

    @Nested
    class SinTokenOFormatoIncorrecto {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"Basic dXNlcjpwYXNz", "Bearer", "Bearer ", "Bearer    ", "Token abc", "Bearerabc"})
        void authorizationAusenteOMalformada_401(String authorization) {
            assertDenied(exchange(PROTECTED, authorization));
        }

        @ParameterizedTest
        @ValueSource(strings = {"abc", "a.b.c", "no.es.un.jwt", "....", "eyJhbGciOiJSUzI1NiJ9.e30."})
        void tokenMalformado_401(String garbage) {
            assertDenied(exchange(PROTECTED, "Bearer " + garbage));
        }

        @ParameterizedTest
        @ValueSource(strings = {"/api/auth/logout/", "/api/auth/logoutx", "/api/auth/login/", "/api/auth/", "/api/auth/users/1/role", "/api/resources"})
        void rutasQueNoSonLasPublicasExactas_exigenToken(String path) {
            assertDenied(exchange(path, null));
        }
    }

    // ---- tokens que no deben aceptarse ----------------------------------------------------------

    @Nested
    class TokensRechazados {

        @Test
        void tokenExpirado_401() {
            assertDenied(exchange(PROTECTED, "Bearer " + token(TestKeys.VALID, USER_ID, "USER", in(-3600))));
        }

        @Test
        void firmadoConOtraClave_401() {
            assertDenied(exchange(PROTECTED, "Bearer " + token(TestKeys.OTHER, USER_ID, "USER", in(900))));
        }

        @Test
        void algoritmoNone_sinFirma_401() {
            String unsigned = Jwts.builder().subject(USER_ID).claim("role", "ADMIN").expiration(in(900)).compact();

            assertDenied(exchange(PROTECTED, "Bearer " + unsigned));
        }

        @Test
        void confusionDeAlgoritmo_hs256FirmadoConLaClavePublica_401() {
            // Ataque clásico: usar la clave pública como secreto HMAC.
            var hmacKey = Keys.hmacShaKeyFor(TestKeys.VALID.getPublic().getEncoded());
            String forged = Jwts.builder().subject(USER_ID).claim("role", "ADMIN").expiration(in(900))
                    .signWith(hmacKey).compact();

            assertDenied(exchange(PROTECTED, "Bearer " + forged));
        }

        @Test
        void tokenAlteradoDespuesDeFirmar_401() {
            String[] parts = validToken().split("\\.");
            String adminPayload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                    ("{\"sub\":\"" + USER_ID + "\",\"role\":\"ADMIN\",\"exp\":9999999999}").getBytes());

            assertDenied(exchange(PROTECTED, "Bearer " + parts[0] + "." + adminPayload + "." + parts[2]));
        }

        @Test
        void sinExpiracion_401() {
            assertDenied(exchange(PROTECTED, "Bearer " + token(TestKeys.VALID, USER_ID, "USER", null)));
        }

        @Test
        void sinSubject_401() {
            assertDenied(exchange(PROTECTED, "Bearer " + token(TestKeys.VALID, null, "USER", in(900))));
        }

        @Test
        void sinRol_401() {
            assertDenied(exchange(PROTECTED, "Bearer " + token(TestKeys.VALID, USER_ID, null, in(900))));
        }

        @Test
        void rolQueNoEsTexto_401() {
            assertDenied(exchange(PROTECTED, "Bearer " + token(TestKeys.VALID, USER_ID, 42, in(900))));
        }

        @ParameterizedTest
        @ValueSource(strings = {"user", "ADMIN;DROP", "ADMIN USER", "AAAAAAAAAAAAAAAAAAAAA", ""})
        void rolConFormatoInvalido_401(String role) {
            assertDenied(exchange(PROTECTED, "Bearer " + token(TestKeys.VALID, USER_ID, role, in(900))));
        }

        @ParameterizedTest
        @ValueSource(strings = {"con espacio", "a/b", "x\r\ny", "ñandú", ""})
        void subjectConCaracteresInvalidos_401(String sub) {
            assertDenied(exchange(PROTECTED, "Bearer " + token(TestKeys.VALID, sub, "USER", in(900))));
        }

        @Test
        void subjectDeMasDe64Caracteres_401() {
            assertDenied(exchange(PROTECTED, "Bearer " + token(TestKeys.VALID, "a".repeat(65), "USER", in(900))));
        }

        @Test
        void subjectDeExactamente64Caracteres_seAcepta() {
            var forwarded = run(exchange(PROTECTED, "Bearer " + token(TestKeys.VALID, "a".repeat(64), "USER", in(900))));

            assertThat(forwarded).isNotNull();
        }
    }

    // ---- identidad falsificada por el cliente ---------------------------------------------------

    @Nested
    class CabecerasFalsificadas {

        @Test
        void rutaProtegida_prevalecenLasDelToken() {
            var forwarded = run(exchange(PROTECTED, "Bearer " + validToken(),
                    "X-User-Role", "ADMIN", "X-User-Id", "otro-usuario"));

            HttpHeaders headers = forwarded.getRequest().getHeaders();
            assertThat(headers.get("X-User-Role")).containsExactly("USER");
            assertThat(headers.get("X-User-Id")).containsExactly(USER_ID);
        }

        @Test
        void logout_tambienEliminaLaIdentidadFalsificada() {
            var forwarded = run(exchange("/api/auth/logout", null,
                    "X-User-Role", "ADMIN", "X-User-Id", "otro", "X-User-Email", "admin@evil.com"));

            assertThat(forwarded).isNotNull();
            assertThat(forwarded.getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Role", "X-User-Email");
        }

        @Test
        void rutaPublica_seEliminan() {
            var forwarded = run(exchange("/api/auth/login", null, "X-User-Role", "ADMIN", "X-User-Id", "otro"));

            assertThat(forwarded.getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Role");
        }

        @Test
        void sinToken_nuncaSeReenvian() {
            assertDenied(exchange(PROTECTED, null, "X-User-Role", "ADMIN", "X-User-Id", "otro"));
        }

        @Test
        void nombreDeCabeceraEnOtraCapitalizacion_tambienSeEliminan() {
            var forwarded = run(exchange("/api/auth/login", null, "x-user-role", "ADMIN"));

            assertThat(forwarded.getRequest().getHeaders()).doesNotContainKey("X-User-Role");
        }
    }

    // ---- X-User-Email ---------------------------------------------------------------------------

    @Nested
    class EmailDelUsuario {

        @Test
        void tokenConEmail_loReenviaEnXUserEmail() {
            var forwarded = run(exchange(PROTECTED, "Bearer " + tokenWithEmail("ana@mail.com")));

            assertThat(forwarded.getRequest().getHeaders().get("X-User-Email")).containsExactly("ana@mail.com");
        }

        @Test
        void tokenSinEmail_noPonenLaCabeceraPeroPasa() {
            var forwarded = run(exchange(PROTECTED, "Bearer " + validToken()));

            assertThat(forwarded).isNotNull();
            assertThat(forwarded.getRequest().getHeaders()).doesNotContainKey("X-User-Email");
        }

        @Test
        void rutaProtegida_prevaleceElDelTokenSobreElFalsificado() {
            var forwarded = run(exchange(PROTECTED, "Bearer " + tokenWithEmail("ana@mail.com"),
                    "X-User-Email", "admin@evil.com"));

            assertThat(forwarded.getRequest().getHeaders().get("X-User-Email")).containsExactly("ana@mail.com");
        }

        @Test
        void tokenSinEmail_seEliminaElFalsificado() {
            var forwarded = run(exchange(PROTECTED, "Bearer " + validToken(), "X-User-Email", "admin@evil.com"));

            assertThat(forwarded.getRequest().getHeaders()).doesNotContainKey("X-User-Email");
        }

        @Test
        void rutaPublica_seEliminaElFalsificadoYNoSePonenCabecerasDeIdentidad() {
            var forwarded = run(exchange("/api/auth/login", null, "x-user-email", "admin@evil.com"));

            assertThat(forwarded.getRequest().getHeaders()).doesNotContainKey("X-User-Email");
        }

        @Test
        void sinToken_elFalsificadoNuncaSeReenvia() {
            assertDenied(exchange(PROTECTED, null, "X-User-Email", "admin@evil.com"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"ana@mail.com\r\nX-User-Role: ADMIN", "ana @mail.com", "sin-arroba", "añ@mail.com", "a@", "<x>\n@y"})
        void emailInseguroOMalFormado_noSePropagaPeroElTokenSigueSiendoValido(String email) {
            var forwarded = run(exchange(PROTECTED, "Bearer " + tokenWithEmail(email)));

            assertThat(forwarded).isNotNull();
            assertThat(forwarded.getRequest().getHeaders()).doesNotContainKey("X-User-Email");
            assertThat(forwarded.getRequest().getHeaders().getFirst("X-User-Role")).isEqualTo("USER");
        }

        @Test
        void emailQueNoEsTexto_401() {
            // claims.get("email", String.class) lanza RequiredTypeException (JwtException): ante la duda, 401.
            assertDenied(exchange(PROTECTED, "Bearer " + tokenWithEmail(42)));
        }

        @Test
        void borde_emailDe254CaracteresSePropagaYDe255No() {
            String email254 = "a".repeat(64) + "@" + "b".repeat(189);
            assertThat(email254).hasSize(254);

            var ok = run(exchange(PROTECTED, "Bearer " + tokenWithEmail(email254)));
            assertThat(ok.getRequest().getHeaders().getFirst("X-User-Email")).isEqualTo(email254);
        }

        @Test
        void borde_emailDe255CaracteresNoSePropaga() {
            String email255 = "a".repeat(65) + "@" + "b".repeat(189);
            assertThat(email255).hasSize(255);

            var forwarded = run(exchange(PROTECTED, "Bearer " + tokenWithEmail(email255)));

            assertThat(forwarded.getRequest().getHeaders()).doesNotContainKey("X-User-Email");
        }
    }

    // ---- documentación (US-GW-02) ------------------------------------------------------------------

    @Nested
    class Documentacion {

        private MockServerWebExchange request(org.springframework.http.HttpMethod method, String path) {
            return MockServerWebExchange.from(MockServerHttpRequest.method(method, path));
        }

        @ParameterizedTest
        @ValueSource(strings = {"/docs/auth/v3/api-docs", "/docs/resources/v3/api-docs", "/docs/bookings/v3/api-docs",
                "/docs/notifications/v3/api-docs"})
        void losCuatroDocumentos_getYHeadSonPublicos(String path) {
            assertThat(run(request(org.springframework.http.HttpMethod.GET, path))).isNotNull();
        }

        @Test
        void head_tambienEsPublico() {
            assertThat(run(request(org.springframework.http.HttpMethod.HEAD, "/docs/auth/v3/api-docs"))).isNotNull();
        }

        @ParameterizedTest
        @ValueSource(strings = {"POST", "PUT", "DELETE", "PATCH"})
        void otrosMetodos_exigenToken(String method) {
            assertDenied(request(org.springframework.http.HttpMethod.valueOf(method), "/docs/auth/v3/api-docs"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"/docs/otro/v3/api-docs", "/docs/auth/v3/api-docs/", "/docs/auth/v3/api-docs/x", "/docs/auth",
                "/docs/auth/v3/api-docs/../../api/bookings/1", "/docs/auth/%2e%2e/v3/api-docs", "/docs/auth/v3/api-docs;x=1",
                "/DOCS/auth/v3/api-docs", "/v3/api-docs", "/swagger-ui.html"})
        void rutasQueNoSonExactamenteLasDeDocumentos_exigenToken(String path) {
            assertDenied(request(org.springframework.http.HttpMethod.GET, path));
        }

        @Test
        void conLaDocumentacionDesactivada_losDocumentosNoSonPublicos() {
            JwtAuthFilter disabled = new JwtAuthFilter(TestKeys.VALID.getPublic(), false);
            var exchange = request(org.springframework.http.HttpMethod.GET, "/docs/auth/v3/api-docs");

            disabled.filter(exchange, chain).block();

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            verifyNoInteractions(chain);
        }

        @Test
        void conLaDocumentacionDesactivada_lasRutasPublicasDeAuthSiguenSiendoPublicas() {
            JwtAuthFilter disabled = new JwtAuthFilter(TestKeys.VALID.getPublic(), false);
            when(chain.filter(any())).thenReturn(Mono.empty());

            disabled.filter(exchange("/api/auth/login", null), chain).block();

            verify(chain).filter(any());
        }

        @Test
        void unDocumentoPublico_tambienEliminaLaIdentidadFalsificada() {
            var forwarded = run(exchange("/docs/auth/v3/api-docs", null, "X-User-Role", "ADMIN", "X-User-Email", "admin@evil.com"));

            assertThat(forwarded.getRequest().getHeaders()).doesNotContainKeys("X-User-Role", "X-User-Id", "X-User-Email");
        }
    }
}
