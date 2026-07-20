# Estado del proyecto

Última revisión: 2026-07-20.

## Alcance actual

El objetivo de la primera versión es controlar localmente Bose QuietComfort Ultra Headphones (2nd Gen) ya emparejados, con una UI Material 3 fiable y sin cuenta ni red.

| Área | Implementado | Prueba automática | Hardware | Notas |
| --- | :---: | :---: | :---: | --- |
| Enumeración de dispositivos bonded | Sí | Parcial | Sí | No realiza discovery BLE. |
| Conexión RFCOMM/SPP y BMAP | Sí | Adapter falso | Sí | Fallback SDP seguro/inseguro y canal 2. |
| Nombre, firmware y batería | Sí | Sí | Sí | Lectura incluida en snapshot. |
| Modo y ajustes ANC/CNC/viento/espacial | Sí | Lectura | Lectura | Escritura limitada a Quiet, Aware e Immersion; Cinema se reconoce al leerlo. |
| Volumen | Sí | Conversión `0..30` ↔ `0..31` | Lectura parcial | La UI usa escala Android `0..30`; silencio y dos niveles intermedios confirmados. Escritura máxima no validada físicamente. |
| EQ | Sí | Lectura/parsing | Lectura | Escritura por banda requiere más validación física. |
| Multipoint y conexiones de fuentes | Sí | Lectura/escritura BMAP y sesión | Sí | Toggle on/off y conexión/desconexión de una segunda fuente confirmados. La lectura usa el bit de valor observado en hardware. La UI relee estrictamente y solo reconecta SPP si se interrumpe. |
| Shortcut | Sí | Lectura/parsing | Parcial | Acciones dependen de capacidades informadas. |
| Entrada en pairing | Sí | Paquete/resultado BMAP | Parcial | El hardware aceptó RESULT sin error; falta confirmar visibilidad desde un segundo dispositivo. |
| Autoconexión y dispositivo recordado | Sí | No | Sí | Preferencias locales. |
| UI Material 3 y sheets | Sí | Sí | Sí | Mutaciones optimistas sin loading global; volumen comprobado por ADB en hardware. |
| Tema sistema/claro/oscuro | Sí | Parcial | Sí | Incluye contraste de barras del sistema. |
| Calibración | Stub | No | No | Visible como “Próximamente”. |

“Parcial” significa que existe evidencia para una parte del flujo, no para todas sus variantes. La tabla debe ser conservadora.

## Hecho hasta ahora

- Separación entre protocolo/sesión JVM y adapter Android.
- Conexión directa bonded por SPP/BMAP.
- Snapshot tolerante a capacidades ausentes.
- Superficie de comandos rápidos y controles completos.
- Home Material 3 con producto, batería, volumen, rejilla y bottom sheets.
- Mutaciones con feedback optimista inmediato y transacciones BMAP serializadas.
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
- El cambio de audio entre dos fuentes conectadas lo arbitran el auricular y la reproducción de cada fuente; la UI no expone routing directo hasta disponer de una confirmación física fiable para este firmware.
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
