package com.proyecto.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Set;

/**
 * Adapta el OpenAPI de un servicio para consumirlo a través del gateway (US-GW-02):
 * las peticiones del Swagger UI salen por {@code /api}, se declara el esquema Bearer JWT y se marcan como
 * públicas las operaciones que el gateway deja pasar sin token. Si el cuerpo no es un OpenAPI, se devuelve igual.
 */
final class OpenApiRewriter {

    static final String BEARER = "bearerAuth";
    private static final List<String> OPERATIONS = List.of("get", "put", "post", "delete", "options", "head", "patch", "trace");

    private final ObjectMapper mapper;
    private final Set<String> publicPaths; // rutas públicas tal como las ve el servicio (sin /api)

    OpenApiRewriter(ObjectMapper mapper, Set<String> publicApiPaths) {
        this.mapper = mapper;
        this.publicPaths = publicApiPaths.stream().map(p -> p.substring("/api".length())).collect(java.util.stream.Collectors.toSet());
    }

    String rewrite(String body) {
        try {
            JsonNode parsed = mapper.readTree(body);
            if (!(parsed instanceof ObjectNode root) || !root.has("openapi")) {
                return body;
            }
            root.putArray("servers").addObject().put("url", "/api").put("description", "api-gateway");

            ObjectNode schemes = root.withObjectProperty("components").withObjectProperty("securitySchemes");
            if (!schemes.has(BEARER)) {
                schemes.putObject(BEARER).put("type", "http").put("scheme", "bearer").put("bearerFormat", "JWT");
            }
            if (!root.has("security")) {
                root.putArray("security").addObject().putArray(BEARER);
            }

            JsonNode paths = root.get("paths");
            if (paths instanceof ObjectNode pathItems) {
                pathItems.fields().forEachRemaining(entry -> {
                    if (publicPaths.contains(entry.getKey()) && entry.getValue() instanceof ObjectNode item) {
                        for (String op : OPERATIONS) {
                            if (item.get(op) instanceof ObjectNode operation) {
                                operation.set("security", mapper.createArrayNode()); // [] = sin token
                            }
                        }
                    }
                });
            }
            return mapper.writeValueAsString(root);
        } catch (JsonProcessingException | RuntimeException e) {
            return body;
        }
    }
}
