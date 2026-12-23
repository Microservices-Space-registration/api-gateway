# api-gateway

Punto único de entrada del sistema de reservas de espacios: valida el JWT (RS256), descarta las cabeceras de identidad que envíe el cliente y reenvía cada petición al microservicio que corresponde con `X-User-Id`, `X-User-Role` y `X-User-Email` (tomados del token firmado).

Si un servicio no responde, el gateway contesta `503` (caído) o `504` (lento) como `application/problem+json`. Rutas públicas (sin token): `/api/auth/register`, `/login`, `/refresh` y `/logout`.

- Stack: Java 17, Spring Boot 3.3, Spring Cloud Gateway (WebFlux).
- Documentación, historias y reglas de negocio: [project-docs](https://github.com/Microservices-Space-registration/project-docs).
- Historia: [US-GW-01](https://github.com/Microservices-Space-registration/api-gateway/issues/1).

## Documentación de las APIs (US-GW-02)
Un solo Swagger UI en `/swagger-ui.html` con los documentos de auth, resources, bookings y notifications (`/docs/<servicio>/v3/api-docs`, sin token). El gateway reescribe cada documento para que "Try it out" salga por `/api` y declara el esquema Bearer JWT (botón Authorize); `register`, `login`, `refresh` y `logout` aparecen sin candado. Si un servicio está caído, su documento da `503` y los demás siguen disponibles. `DOCS_ENABLED=false` quita el UI y los documentos (producción).
