# 0002 — Sesión como módulo profundo

- Estado: aceptada
- Fecha: 2026-07-20

## Contexto

Conectar, serializar comandos, manejar errores, persistir la selección y refrescar estado son responsabilidades relacionadas. Repartirlas entre ViewModel y composables produciría estados divergentes y dificultaría pruebas futuras.

## Decisión

`HeadsetSession` posee transporte, cliente, `HeadsetState`, snapshot confirmado y mutaciones
pendientes. Su interface expone conexión, selección, refresh y `apply(HeadsetCommand)`.
`DeviceDirectory`, `SessionSettings` y `ByteTransport` forman seams inyectables.

La UI recibe una proyección optimista inmediatamente. Conexión, desconexión, refresh y writes se
serializan; cada write ejecuta después una confirmación física dirigida. El resultado del dispositivo
reconcilia la UI. Tras un write fallido se intenta también esa lectura por si la operación llegó de
forma parcial; si no puede confirmarse, se revierte al último snapshot confirmado sin borrar
mutaciones posteriores pendientes.

## Consecuencias

- Los callers aprenden una interface pequeña y no conocen detalles BMAP.
- El dispositivo sigue siendo la fuente de verdad aunque la UI responda antes que el transporte.
- No se requiere snapshot completo tras cada write: basta una lectura dirigida que confirme la
  familia afectada.
- Los cambios de valor pueden coalescer; play/pause/skip y otras acciones discretas conservan cada tap.
- Las pruebas de sesión usan adapters falsos para cubrir optimismo, confirmación, rollback,
  coalescing, acciones discretas y generaciones de conexión.
- Compose no debe saltarse el módulo llamando a `BmapClient`.
