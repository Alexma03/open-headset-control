# Estado del proyecto

Última revisión: 2026-07-21.

## Alcance actual

El objetivo de la primera versión es controlar localmente Bose QuietComfort Ultra Headphones (2nd Gen) ya emparejados, con una UI Material 3 fiable y sin cuenta ni red.

| Área | Implementado | Prueba automática | Hardware | Notas |
| --- | :---: | :---: | :---: | --- |
| Enumeración de dispositivos bonded | Sí | Parcial | Sí | No realiza discovery BLE. |
| Conexión RFCOMM/SPP y BMAP | Sí | Adapter falso | Sí | Fallback SDP seguro/inseguro y canal 2. Drain largo + discardPending en rama experimental. |
| Nombre, firmware y batería | Sí | Sí | Sí | Lectura incluida en snapshot. |
| Modo y ajustes ANC/CNC/viento/espacial | Sí | Lectura | Lectura | Escrituras requieren matriz de firmware más amplia. |
| Volumen | Sí | Lectura | Lectura | Escritura usa SETGET y fallback SET. Mutación optimista en rama experimental (JVM). |
| EQ | Sí | Lectura/parsing | Lectura | Escritura por banda requiere más validación física. |
| Multipoint y fuente activa | Sí | Lectura/parsing + Connect/Disconnect | Sí (connect) | Switch = connect/disconnect. Fuente activa solo lectura (`[5.1]`). Routing no cambia audio audible en HW; retirado de la UI. Settle/reconnect + auto-refresh de fuentes en rama experimental. |
| Shortcut | Sí | Lectura/parsing | Parcial | Acciones dependen de capacidades informadas. |
| Entrada en pairing | Sí | Sí (correlación) | No publicada como validada | Operación sensible; espera RESULT/ERROR terminal. |
| Autoconexión y dispositivo recordado | Sí | No | Sí | Preferencias locales. |
| UI Material 3 y sheets | Sí | Sí | Sí | Diseño adaptable con scroll. |
| Tema sistema/claro/oscuro | Sí | Parcial | Sí | Incluye contraste de barras del sistema. |
| Calibración | Stub | No | No | Visible como “Próximamente”. |

“Parcial” significa que existe evidencia para una parte del flujo, no para todas sus variantes. La tabla debe ser conservadora.

> Nota experimental (`experiment/pr2-valuable-bits`): estado optimista, coalescing ~100 ms, confirmación local sin `snapshot()` completo tras mutaciones normales, correlación BMAP estricta, drain SPP y auto-refresh de fuentes — portado/ajustado desde PR #2 **sin** `RouteTo`. Pendiente de validación en hardware antes de merge a `main`.

## Hecho hasta ahora

- Separación entre protocolo/sesión JVM y adapter Android.
- Conexión directa bonded por SPP/BMAP.
- Snapshot tolerante a capacidades ausentes.
- Superficie de comandos rápidos y controles completos.
- Home Material 3 con producto, batería, volumen, rejilla y bottom sheets.
- Temas persistentes sistema, claro y oscuro con contraste de system bars.
- Pruebas JVM, pruebas instrumentadas Compose, lint y CI pública.
- Limpieza del repositorio: sin datos personales ni artefactos de terceros.

## Por qué está construido así

- **Bonded + SPP:** reduce permisos y evita depender del discovery BLE para cada conexión.
- **`HeadsetSession` profundo:** concentra lifecycle, concurrencia, errores y actualización del snapshot.
- **`ByteTransport` como seam:** permite probar BMAP sin Android ni hardware.
- **Shell de presentación:** evita acoplar Compose al protocolo y prepara otras superficies futuras.
- **Relectura después de escribir:** el dispositivo es la fuente de verdad.
- **Sin Internet:** minimiza superficie de privacidad y dependencia operativa.
- **Material 3 propio:** busca coherencia Android, accesibilidad y temas diferenciados sin clonar la app oficial.

## Limitaciones conocidas

- Compatibilidad enfocada en un modelo/product family; otros auriculares Bose no están garantizados.
- Parte del protocolo se infiere por comportamiento y puede cambiar con firmware.
- La lectura RFCOMM usa ventanas temporales y todavía no tiene un parser incremental persistente.
- La cobertura de sesión, errores, reconexión y shell es insuficiente.
- No hay releases firmadas ni distribución por tienda.
- El namespace conserva un nombre histórico.

## Roadmap recomendado

1. Añadir tests de `HeadsetSession` y `DefaultHeadsetControlShell`.
2. Crear una matriz física reproducible por firmware para cada mutación.
3. Mejorar buffering/correlación de respuestas BMAP y cancelación de operaciones.
4. Completar accesibilidad y pruebas de tema/estados de error.
5. Investigar calibración mediante evidencia original y fixtures anonimizados.
6. Preparar firma, versionado y releases reproducibles cuando el núcleo sea estable.

## Fuera de alcance por ahora

- Cuenta Bose, servicios cloud o telemetría.
- Redistribución de software o recursos propietarios.
- iOS, Wear OS o escritorio hasta estabilizar el módulo de sesión.
- Compatibilidad universal con todos los dispositivos Bose.
