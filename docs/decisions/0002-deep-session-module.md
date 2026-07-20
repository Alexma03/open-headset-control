# 0002 — Sesión como módulo profundo

- Estado: aceptada
- Fecha: 2026-07-20

## Contexto

Conectar, serializar comandos, manejar errores, persistir la selección y refrescar estado son responsabilidades relacionadas. Repartirlas entre ViewModel y composables produciría estados divergentes y dificultaría pruebas futuras.

## Decisión

`HeadsetSession` posee transporte, cliente y `HeadsetState`. Su interface expone conexión, selección, refresh y `apply(HeadsetCommand)`. `DeviceDirectory`, `SessionSettings` y `ByteTransport` forman seams inyectables.

## Consecuencias

- Los callers aprenden una interface pequeña y no conocen detalles BMAP.
- El dispositivo sigue siendo la fuente de verdad después de cada mutación.
- Las pruebas de sesión pueden usar adapters falsos, aunque esa cobertura aún debe ampliarse.
- Compose no debe saltarse el módulo llamando a `BmapClient`.
