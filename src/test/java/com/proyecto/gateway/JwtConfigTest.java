package com.proyecto.gateway;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtConfigTest {

    private final JwtConfig config = new JwtConfig();

    @Test
    void pemValido_seConvierteEnLaMismaClave() {
        PublicKey parsed = JwtConfig.parsePublicKey(TestKeys.publicKeyPem(TestKeys.VALID));

        assertThat(parsed.getEncoded()).isEqualTo(TestKeys.VALID.getPublic().getEncoded());
    }

    @Test
    void pemSinCabecerasYConSaltosDeLinea_seAcepta() {
        String raw = Base64.getEncoder().encodeToString(TestKeys.VALID.getPublic().getEncoded());

        assertThat(JwtConfig.parsePublicKey("\n  " + raw.substring(0, 20) + "\n" + raw.substring(20) + "  \n"))
                .isEqualTo(TestKeys.VALID.getPublic());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "no es base64 !!!", "AAAA", "-----BEGIN PUBLIC KEY-----\n-----END PUBLIC KEY-----"})
    void contenidoQueNoEsUnaClaveRsa_fallaConMensajeClaro(String pem) {
        assertThatThrownBy(() -> JwtConfig.parsePublicKey(pem))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PEM RSA");
    }

    @Test
    void claveLeidaDeArchivo_seCargaEnElBean(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("public.pem"), TestKeys.publicKeyPem(TestKeys.VALID));

        assertThat(config.jwtPublicKey(file.toString())).isEqualTo(TestKeys.VALID.getPublic());
    }

    @Test
    void archivoInexistente_fallaAlArrancarIndicandoLaRuta(@TempDir Path dir) {
        String missing = dir.resolve("no-existe.pem").toString();

        assertThatThrownBy(() -> config.jwtPublicKey(missing))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(missing);
    }
}
