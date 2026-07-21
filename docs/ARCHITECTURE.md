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
- `HeadsetSession`: propietario del ciclo de conexión y de `HeadsetState`.
- `HeadsetControlShell` y modelos: interface independiente de Compose.
- `FakeByteTransport`: adapter determinista para pruebas.

`HeadsetSession` es el único propietario del cliente y transporte activos. Serializa las operaciones de dispositivo a través del transporte, mueve I/O fuera del hilo principal y publica un único `StateFlow`.

### `:app`

Contiene los adapters Android y la presentación:

- `HeadsetApplication` / `HeadsetRuntime`: poseen la sesión a nivel de proceso.
- `AndroidDeviceDirectory` y `BoseDeviceFinder`: Bluetooth del sistema.
- `SppTransport`: socket RFCOMM, timeouts y fallback de conexión.
- `HeadsetConnectionService`: FGS `connectedDevice` + card MediaStyle de controles.
- `HeadsetCompanionService` / `CompanionPresence`: presence Classic (API 31+).
- `LocalNowPlayingSource` / `HeadsetNotificationListener`: MediaSession local opt-in.
- `DefaultHeadsetControlShell`: proyecta `HeadsetState` a `ShellModel`.
- `HeadsetRuntime`: fusiona fuente BMAP + pista local en `NowPlayingChrome`.
- `HeadsetViewModel`: observa el runtime; no cierra el socket al destruir la UI.
- `MainScreen`: render declarativo Material 3.
- `DevicePreferences`: tema, autoconexión y segundo plano.

## Interfaces e invariantes

### `ByteTransport`

Su interface es conexión, cierre y una transacción `sendRecv`. Los callers no conocen sockets, SDP, canales RFCOMM ni timeouts. Las transacciones deben estar serializadas porque las respuestas BMAP comparten el mismo stream.

### `DeviceDirectory`

Solo devuelve dispositivos bonded. La app no hace discovery BLE y no solicita `BLUETOOTH_SCAN` para el camino normal. `openTransport` debe rechazar una dirección que no esté ya emparejada.

### `HeadsetSession`

- Nunca publica `connected = true` antes de conectar y obtener un snapshot inicial.
- `connect()` es idempotente si ya hay transporte vivo a la misma dirección.
- Una mutación correcta vuelve a leer el snapshot en vez de asumir el nuevo valor.
- Cualquier fallo de conexión limpia cliente y transporte.
- El último dispositivo elegido y la preferencia de autoconexión se guardan mediante `SessionSettings`.
- Las operaciones sin cliente activo no envían comandos.
- La vida del proceso la posee `HeadsetRuntime`, no el ViewModel.

### `HeadsetControlShell`

Compose conoce `ShellModel` y `ShellIntent`, no `BmapClient`. El shell traduce controles rápidos y completos a `HeadsetCommand`, además de mantener navegación efímera de sheets y modales.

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
- `BmapClient` es síncrono y `SppTransport` usa polling con pequeños sleeps; `HeadsetSession` lo confina al dispatcher de I/O.
- Falta cobertura unitaria directa de `HeadsetSession` y `DefaultHeadsetControlShell`.
- La pantalla principal es todavía un archivo Compose grande y deberá extraerse por superficies coherentes, sin mover estado de dominio a la UI.
