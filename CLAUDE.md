# CLAUDE.md: api-gateway

Las reglas de negocio, historias, arquitectura y convenciones de todo el sistema están en el repo hermano `project-docs`: lee su `CLAUDE.md` primero y trabaja una historia por rama y PR (flujo y definición de hecho allí).

Lo propio de este repo:
- Es la única pieza que valida el JWT (RN-AUTH-09, RN-AUTH-10). Solo conoce la clave **pública**; nunca debe tener la privada.
- Ante cualquier duda sobre un token, responde 401: cierra por defecto.
- `mvn test` para pruebas; `mvn verify` en CI.
