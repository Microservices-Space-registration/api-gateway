package com.proyecto.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/** URL de cada servicio (clave = nombre en la ruta pública: auth, resources, bookings, notifications). */
@ConfigurationProperties("gateway")
public record GatewayProperties(Map<String, String> services, Docs docs) {

    public record Docs(boolean enabled) {
    }
}
