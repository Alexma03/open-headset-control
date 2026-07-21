# Arquitectura

## Intención

La aplicación separa el protocolo y la sesión de los detalles de Android y Compose. La razón es concentrar la complejidad Bluetooth/BMAP en módulos profundos, hacerla comprobable mediante adapters falsos y permitir otras superficies de presentación sin duplicar el protocolo.

## Flujo principal

```text
MainScreen (Compose)
    │ ShellIntent / ShellModel
    ▼
HeadsetControlShell
    │ proyecta estado y navegación
    ▼
HeadsetSession
    │ conexión, concurrencia, errores y comandos
    ▼
BmapClient
    │ paquetes y semántica BMAP
    ▼
BmapExchange
    │ buffering, correlación y terminalidad
    ▼
ByteTransport
    │
    ├── SppTransport (Android/RFCOMM)
    └── FakeByteTransport (pruebas JVM)
```

`DeviceDirectory` forma el segundo seam de plataforma: enumera dispositivos ya emparejados y crea un `ByteTransport` para una dirección seleccionada. `AndroidDeviceDirectory` es su adapter actual.

## Módulos y propiedad del estado

### `:headset-core`

No depende de Android. Contiene:

- `BmapProtocol`: framing y parsing de paquetes.
- `BmapClient`: operaciones de alto nivel y proyección a `DeviceSnapshot`.
- `BmapExchange`: transacciones serializadas, buffering incremental y correlación de respuestas.
- `HeadsetSession`: propietario del ciclo de conexión y de `HeadsetState`.
- `HeadsetControlShell` y modelos: interface independiente de Compose.
- `FakeByteTransport`: adapter determinista para pruebas.

`HeadsetSession` es el único propietario del cliente y transporte activos. Serializa conexión,
desconexión, refresh y mutaciones mediante un único coordinador, mueve I/O fuera del hilo principal y
publica un único `StateFlow`. Una generación de conexión invalida resultados de trabajos antiguos.

### `:app`

Contiene los adapters Android y la presentación:

- `HeadsetApplication` / `HeadsetRuntime`: poseen la sesión a nivel de proceso.
- `AndroidDeviceDirectory` y `BoseDeviceFinder`: Bluetooth del sistema.
- `SppTransport`: socket RFCOMM, timeouts y fallback de conexión.
- `HeadsetConnectionService`: FGS `connectedDevice` + card MediaStyle de controles.
- `HeadsetCompanionService` / `CompanionPresence`: presence Classic (API 31+).
- `LocalNowPlayingSource` / `HeadsetNotificationListener`: MediaSession local opt-in.
- `DefaultHeadsetControlShell`: única proyección de `HeadsetState` + entorno Android a `ShellModel`.
- `HeadsetRuntime`: posee la sesión y expone solo `ShellModel`/`ShellIntent` a sus adapters.
- `HeadsetViewModel`: observa el runtime; no cierra el socket al destruir la UI.
- `MainScreen`: render declarativo Material 3.
- `DevicePreferences`: tema, autoconexión y segundo plano.

## Interfaces e invariantes

### `ByteTransport`

Su interface es conexión, cierre, escritura y lectura de chunks con timeout. Los callers no conocen
sockets, SDP ni canales RFCOMM. `BmapExchange`, no el adapter, posee framing incremental,
serialización, correlación por fblock/function y criterios STATUS/RESULT/ERROR.

### `DeviceDirectory`

Solo devuelve dispositivos bonded. La app no hace discovery BLE y no solicita `BLUETOOTH_SCAN` para el camino normal. `openTransport` debe rechazar una dirección que no esté ya emparejada.

### `HeadsetSession`

- Nunca publica `connected = true` antes de conectar y obtener un snapshot inicial.
- `connect()` es idempotente si ya hay transporte vivo a la misma dirección.
- Una mutación proyecta inmediatamente su valor optimista y luego ejecuta una confirmación dirigida
  en segundo plano. La respuesta física sustituye la proyección; un fallo revierte al último snapshot
  confirmado, conserva mutaciones posteriores pendientes y publica un error recuperable.
- Los writes de valor pueden coalescer al último valor pendiente. Las acciones discretas de
  transporte nunca se coalescen.
- Cualquier fallo de conexión limpia cliente y transporte.
- El último dispositivo elegido y la preferencia de autoconexión se guardan mediante `SessionSettings`.
- Las operaciones sin cliente activo no envían comandos.
- La vida del proceso la posee `HeadsetRuntime`, no el ViewModel.

### `HeadsetControlShell`

Compose conoce únicamente `ShellModel` y `ShellIntent`: no importa modelos BMAP ni construye
`HeadsetCommand`. El shell traduce controles rápidos y completos, fusiona reproducción local/BMAP y
mantiene navegación efímera de sheets y modales. La notificación consume el mismo modelo inmutable.

## Dónde hacer cada cambio

| Cambio | Lugar principal |
| --- | --- |
| Nuevo campo o paquete BMAP | `headset-core/.../bmap/` |
| Nueva operación de dominio | `HeadsetCommand` y `HeadsetSession` |
| Nuevo transporte o plataforma | adapter de `ByteTransport`/`DeviceDirectory` |
| Proyección o interacción UI | `DefaultHeadsetControlShell` |
| Layout, accesibilidad o Material 3 | `MainScreen` y `theme/` |
| Preferencia local Android | `data/` |

## Deuda conocida

- El namespace conserva el nombre inicial `com.example.bosealexcontrol`; su migración debe ser un cambio aislado.
- `BmapClient` es síncrono y `SppTransport` aún sondea `InputStream.available()` con sleeps breves;
  `HeadsetSession` lo confina al dispatcher de I/O y `BmapExchange` conserva frames parciales.
- Faltan pruebas Android del lifecycle real del FGS/Companion y validación prolongada con pantalla apagada.
- La pantalla principal es todavía un archivo Compose grande y deberá extraerse por superficies coherentes, sin mover estado de dominio a la UI.
