package com.proyecto.gateway;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Único punto donde se valida el access token (RN-AUTH-09, RN-AUTH-10).
 * Cierra por defecto: ante cualquier duda sobre el token responde 401.
 */
@Component
public class JwtAuthFilter implements GlobalFilter, Ordered {

    static final String HEADER_USER_ID = "X-User-Id";
    static final String HEADER_USER_ROLE = "X-User-Role";
    static final String HEADER_USER_EMAIL = "X-User-Email";

    private static final String BEARER = "Bearer ";
    // Rutas exactas: /api/auth/login/ (con barra final) o /api/auth/users/... sí exigen token.
    // logout es público porque su credencial es el refresh token (cookie), no el access token: con el access vencido
    // el usuario debe poder cerrar sesión igual.
    static final Set<String> PUBLIC_PATHS =
            Set.of("/api/auth/register", "/api/auth/login", "/api/auth/refresh", "/api/auth/logout");
    // Los valores van a una cabecera: solo caracteres que no permitan inyectar nada.
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private static final Pattern SAFE_ROLE = Pattern.compile("[A-Z_]{1,20}");
    // ASCII imprimible sin espacios y con arroba: nada que permita saltos de línea ni codificaciones ambiguas en la cabecera.
    // shortcut: un email con caracteres no ASCII no se propaga (el servicio que lo necesite responde 401); si hace falta, codificarlo en Base64.
    private static final Pattern SAFE_EMAIL = Pattern.compile("[\\x21-\\x7E]{3,254}");

    // US-GW-02: los documentos OpenAPI enrutados (solo lectura) no exigen token mientras DOCS_ENABLED no sea false.
    // El Swagger UI y su configuración los sirve el propio gateway (springdoc), fuera de las rutas: este filtro no los ve.
    private static final Set<String> DOCS_PATHS = Set.copyOf(DocsConfig.SERVICES.stream().map(DocsConfig::docsPath).toList());

    private final JwtParser parser;
    private final boolean docsEnabled;

    public JwtAuthFilter(PublicKey publicKey) {
        this(publicKey, true);
    }

    @Autowired
    public JwtAuthFilter(PublicKey publicKey, @Value("${gateway.docs.enabled:true}") boolean docsEnabled) {
        this.docsEnabled = docsEnabled;
        // verifyWith(PublicKey) solo admite algoritmos asimétricos: un token HS256 o "none" se rechaza.
        this.parser = Jwts.parser().verifyWith(publicKey).build();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        // Nunca se confía en la identidad que declare el cliente.
        ServerHttpRequest.Builder forwarded = request.mutate().headers(h -> {
            h.remove(HEADER_USER_ID);
            h.remove(HEADER_USER_ROLE);
            h.remove(HEADER_USER_EMAIL);
        });

        if (isPublic(request)) {
            return chain.filter(exchange.mutate().request(forwarded.build()).build());
        }

        String authorization = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return unauthorized(exchange, "Falta el token de acceso");
        }

        String userId;
        String role;
        String email;
        try {
            Claims claims = parser.parseSignedClaims(authorization.substring(BEARER.length()).trim()).getPayload();
            userId = claims.getSubject();
            role = claims.get("role", String.class);
            email = claims.get("email", String.class);
            if (claims.getExpiration() == null || userId == null || role == null
                    || !SAFE_ID.matcher(userId).matches() || !SAFE_ROLE.matcher(role).matches()) {
                return unauthorized(exchange, "Token inválido");
            }
        } catch (JwtException | IllegalArgumentException e) {
            return unauthorized(exchange, "Token inválido o expirado");
        }

        forwarded.header(HEADER_USER_ID, userId).header(HEADER_USER_ROLE, role);
        if (email != null && email.contains("@") && SAFE_EMAIL.matcher(email).matches()) {
            forwarded.header(HEADER_USER_EMAIL, email);
        }
        return chain.filter(exchange.mutate().request(forwarded.build()).build());
    }

    private boolean isPublic(ServerHttpRequest request) {
        String path = request.getPath().value();
        if (PUBLIC_PATHS.contains(path)) {
            return true;
        }
        return docsEnabled && DOCS_PATHS.contains(path)
                && (request.getMethod() == HttpMethod.GET || request.getMethod() == HttpMethod.HEAD);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange, String detail) {
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        // detail es siempre una constante de este archivo, nunca texto del cliente.
        byte[] body = ("{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,\"detail\":\""
                + detail + "\"}").getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }
}
