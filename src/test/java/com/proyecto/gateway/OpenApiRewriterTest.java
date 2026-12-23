package com.proyecto.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiRewriterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final OpenApiRewriter rewriter = new OpenApiRewriter(MAPPER, JwtAuthFilter.PUBLIC_PATHS);

    private static final String AUTH_DOC = """
            {"openapi":"3.0.1","info":{"title":"auth","version":"1"},
             "servers":[{"url":"http://auth-service:8081","description":"Generated server url"}],
             "paths":{
               "/auth/register":{"post":{"summary":"Registrarme","responses":{"201":{"description":"ok"}}}},
               "/auth/login":{"post":{"summary":"Login","responses":{"200":{"description":"ok"}}}},
               "/auth/users/{id}/role":{"put":{"summary":"Rol","responses":{"200":{"description":"ok"}}},
                                         "get":{"summary":"Ver","responses":{"200":{"description":"ok"}}}}}}
            """;

    private JsonNode rewritten(String body) throws Exception {
        return MAPPER.readTree(rewriter.rewrite(body));
    }

    @Test
    void CA3_laspeticionesDelUiSalenPorElGateway_apiEsElUnicoServidor() throws Exception {
        JsonNode doc = rewritten(AUTH_DOC);

        assertThat(doc.get("servers")).hasSize(1);
        assertThat(doc.at("/servers/0/url").asText()).isEqualTo("/api");
    }

    @Test
    void CA3_declaraElEsquemaBearerJwtYLoAplicaAToda_laApi() throws Exception {
        JsonNode doc = rewritten(AUTH_DOC);

        assertThat(doc.at("/components/securitySchemes/bearerAuth/type").asText()).isEqualTo("http");
        assertThat(doc.at("/components/securitySchemes/bearerAuth/scheme").asText()).isEqualTo("bearer");
        assertThat(doc.at("/components/securitySchemes/bearerAuth/bearerFormat").asText()).isEqualTo("JWT");
        assertThat(doc.at("/security/0/bearerAuth").isArray()).isTrue();
    }

    @Test
    void lasOperacionesPublicasSeMarcanSinToken_yLasProtegidasHeredanElGlobal() throws Exception {
        JsonNode doc = rewritten(AUTH_DOC);

        assertThat(doc.at("/paths/~1auth~1register/post/security").isArray()).isTrue();
        assertThat(doc.at("/paths/~1auth~1register/post/security")).isEmpty();
        assertThat(doc.at("/paths/~1auth~1login/post/security")).isEmpty();
        assertThat(doc.at("/paths/~1auth~1users~1{id}~1role/put").has("security")).isFalse();
        assertThat(doc.at("/paths/~1auth~1users~1{id}~1role/get").has("security")).isFalse();
    }

    @Test
    void siElServicioYaDeclaraSuEsquemaOSuSeguridad_nosePisa() throws Exception {
        String own = """
                {"openapi":"3.0.1","components":{"securitySchemes":{"bearerAuth":{"type":"http","scheme":"bearer","description":"propio"}}},
                 "security":[{"otro":[]}],"paths":{}}
                """;

        JsonNode doc = rewritten(own);

        assertThat(doc.at("/components/securitySchemes/bearerAuth/description").asText()).isEqualTo("propio");
        assertThat(doc.at("/security/0").has("otro")).isTrue();
        assertThat(doc.at("/servers/0/url").asText()).isEqualTo("/api");
    }

    @Test
    void esIdempotente_reescribirDosVecesDaLoMismo() {
        String once = rewriter.rewrite(AUTH_DOC);
        assertThat(rewriter.rewrite(once)).isEqualTo(once);
    }

    @Test
    void documentoSinPathsNiComponents_seCompleta() throws Exception {
        JsonNode doc = rewritten("{\"openapi\":\"3.0.1\"}");

        assertThat(doc.at("/servers/0/url").asText()).isEqualTo("/api");
        assertThat(doc.at("/components/securitySchemes/bearerAuth").isObject()).isTrue();
    }

    @Test
    void soloMarcaLasRutasPublicasExactas_noPorPrefijo() throws Exception {
        String doc = """
                {"openapi":"3.0.1","paths":{"/auth/login/extra":{"post":{"responses":{}}},"/auth/refresh":{"post":{"responses":{}}}}}
                """;

        JsonNode result = rewritten(doc);

        assertThat(result.at("/paths/~1auth~1login~1extra/post").has("security")).isFalse();
        assertThat(result.at("/paths/~1auth~1refresh/post").has("security")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "no es json", "[1,2,3]", "{\"error\":\"x\"}", "{\"openapi\":", "null", "42", "\"texto\""})
    void loQueNoEsUnOpenApi_sedevuelveIgual(String body) {
        assertThat(rewriter.rewrite(body)).isEqualTo(body);
    }

    @Test
    void conPathsNoObjeto_noRompeYReescribeLoDemas() throws Exception {
        JsonNode doc = rewritten("{\"openapi\":\"3.0.1\",\"paths\":[1,2]}");

        assertThat(doc.at("/servers/0/url").asText()).isEqualTo("/api");
    }

    @Test
    void sinRutasPublicasConocidas_ningunaOperacionSeMarca() throws Exception {
        OpenApiRewriter none = new OpenApiRewriter(MAPPER, Set.of());

        JsonNode doc = MAPPER.readTree(none.rewrite(AUTH_DOC));

        assertThat(doc.at("/paths/~1auth~1register/post").has("security")).isFalse();
    }
}
