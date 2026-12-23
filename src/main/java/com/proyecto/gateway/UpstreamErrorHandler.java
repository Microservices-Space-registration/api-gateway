package com.proyecto.gateway;

import io.netty.handler.timeout.ReadTimeoutException;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;

/**
 * Errores del propio gateway como application/problem+json: servicio caído → 503, servicio lento → 504,
 * ruta inexistente → 404. El resto de errores sigue en el manejador por defecto (que registra y responde 500).
 * El detalle es siempre una constante: nunca se devuelve el mensaje de la excepción (podría filtrar hosts internos).
 */
@Component
@Order(-2) // antes del manejador por defecto de Spring Boot (-1)
public class UpstreamErrorHandler implements ErrorWebExceptionHandler {

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        HttpStatusCode status = statusFor(ex);
        if (status == null || exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }
        var response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        byte[] body = ("{\"type\":\"about:blank\",\"title\":\"" + title(status) + "\",\"status\":" + status.value()
                + ",\"detail\":\"" + detail(status) + "\"}").getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    static HttpStatusCode statusFor(Throwable ex) {
        int depth = 0;
        for (Throwable t = ex; t != null && depth < 10; t = t.getCause(), depth++) {
            if (t instanceof ConnectException || t instanceof UnknownHostException || t instanceof UnresolvedAddressException) {
                return HttpStatus.SERVICE_UNAVAILABLE;
            }
            if (t instanceof TimeoutException || t instanceof ReadTimeoutException) {
                return HttpStatus.GATEWAY_TIMEOUT;
            }
            if (t instanceof ResponseStatusException rse
                    && (rse.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)
                    || rse.getStatusCode().isSameCodeAs(HttpStatus.GATEWAY_TIMEOUT)
                    || rse.getStatusCode().isSameCodeAs(HttpStatus.SERVICE_UNAVAILABLE))) {
                return rse.getStatusCode();
            }
        }
        return null;
    }

    private static String title(HttpStatusCode status) {
        return HttpStatus.valueOf(status.value()).getReasonPhrase();
    }

    private static String detail(HttpStatusCode status) {
        return switch (status.value()) {
            case 404 -> "No existe esa ruta";
            case 504 -> "El servicio tardó demasiado en responder";
            default -> "El servicio no está disponible, intente de nuevo en unos segundos";
        };
    }
}
