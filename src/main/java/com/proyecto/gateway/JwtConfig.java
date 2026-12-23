package com.proyecto.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** Carga la clave pública RSA con la que auth-service firma los tokens (RN-AUTH-09). */
@Configuration
class JwtConfig {

    @Bean
    PublicKey jwtPublicKey(@Value("${jwt.public-key-file}") String file) {
        try {
            return parsePublicKey(Files.readString(Path.of(file)));
        } catch (IOException e) {
            // falla al arrancar: sin clave el gateway no puede validar nada
            throw new IllegalStateException("No se pudo leer la clave pública JWT: " + file, e);
        }
    }

    static PublicKey parsePublicKey(String pem) {
        try {
            byte[] der = Base64.getDecoder().decode(pem.replaceAll("-----(BEGIN|END) PUBLIC KEY-----|\\s", ""));
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("La clave pública JWT no es un PEM RSA (X.509) válido", e);
        }
    }
}
