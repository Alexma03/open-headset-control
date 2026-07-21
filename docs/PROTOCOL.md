# Protocolo y transporte

## Alcance

Esta documentación describe únicamente la implementación original visible en el repositorio. No incluye volcados, aplicaciones de terceros ni identificadores de dispositivos reales.

## Elección del transporte

La app usa Bluetooth Classic RFCOMM/SPP sobre dispositivos ya emparejados. Este camino se eligió porque ofrece un stream bidireccional estable para BMAP y evita que la conexión normal dependa de discovery BLE, asociación en la nube o una cuenta.

`SppTransport` intenta, en orden:

1. Socket seguro con el UUID estándar SPP.
2. Socket inseguro con el mismo UUID.
3. Canal RFCOMM 2 mediante el método de plataforma disponible por reflexión.

Antes de conectar intenta cancelar discovery. La ausencia de `BLUETOOTH_SCAN` se tolera porque no es necesario para enumerar dispositivos bonded.

## Framing BMAP

Un paquete se representa como:

```text
[fblock:1][function:1][operator:1][payloadLength:1][payload:N]
```

El tamaño máximo del payload producido por `BmapProtocol.packet` es 255 bytes. `parseAvailable`
devuelve las tramas completas y el sufijo parcial; `BmapExchange` conserva ese sufijo para el siguiente
read. `parseAll` sigue disponible para fixtures completos.

Los operadores implementados incluyen GET, SET, SETGET, STATUS, ERROR, START, RESULT y PROCESSING.
Una transacción solo acepta paquetes con su fblock/function; los demás quedan como eventos no
solicitados y nunca se usan como fallback de respuesta.

## Modelo de transacción

`ByteTransport` solo abre/cierra el canal, escribe bytes y entrega chunks leídos. `BmapExchange`
serializa transacciones, conserva sufijos incompletos entre reads, correlaciona por fblock/function y
espera según la semántica de cada intercambio: primera respuesta, ventana de quietud o RESULT/ERROR.
Las notificaciones no correlacionadas se conservan en vez de descartarse antes del siguiente write.

No hagas I/O BMAP fuera de `BmapExchange` ni abras llamadas paralelas sobre el mismo stream.

## Direcciones conocidas

`WolverineAddrs` centraliza los pares fblock/function usados por el modelo objetivo. No dupliques estos números fuera de `BmapProtocol.kt`.

Las operaciones actuales cubren:

- Identidad, firmware y batería.
- Modo y ajustes de audio.
- EQ, volumen, multipoint y shortcut.
- Lista de dispositivos, connect/disconnect de emparejados, lectura de fuente activa y modo pairing.

DeviceManagement mutaciones expuestas:

| Función | Operador | Payload |
| --- | --- | --- |
| Connect `[4.1]` | START | `0x00` + MAC (6) |
| Disconnect `[4.2]` | START | MAC (6) |

`[5.1]` Source es GET de solo lectura (MAC activa). Routing `[4.12]` existe en el protocolo Bose pero en QC Ultra 2nd Gen no cambia el audio A2DP audible entre dos fuentes ya conectadas; la app no lo expone.

### Controles de transporte `[5.3]` / estado `[5.4]`

`AudioManagement.Control` START con 1 byte (`AudioControlValue`, RE bosectl / APK Bose):

| Valor | Acción |
| --- | --- |
| `0x01` | PLAY |
| `0x02` | PAUSE |
| `0x03` | TRACK_FORWARD |
| `0x04` | TRACK_BACK |

Los cascos reenvían el comando por AVRCP a la fuente activa multipunto. Si START devuelve error 5 (auth), la app reintenta con SETGET.

Estado de reproducción: GET `[5.4]` (`AudioManagementStatus`) → `[status:u8][position:u16 BE]` con `AudioStatusValue` (0 stop, 1 play, 2 pause). La UI y la notificación usan este valor (con optimistic update al pulsar play/pause).

### Now playing / metadatos de pista

`AudioManagementNowPlaying` = Function ID **6** (`[5.6]`), confirmado en Bose Music (`BmapFunction.AudioManagementNowPlaying`).

Petición: **START** vacío (no GET). Respuesta:

1. `PROCESSING` — reinicia acumulador de atributos
2. N× `STATUS` — payload `[attr:u8][metadata UTF-8…]` (`NowPlayingAttribute`: 0 título, 1 artista, 2 álbum, …)
3. `RESULT` — cierra el intercambio

La app envía START y `BmapExchange` acumula PROCESSING/STATUS hasta RESULT; después proyecta
título/artista al chrome de now playing.

Evidencia HW (QC Ultra 2nd Gen, 2026-07-21):

- Fuente Mac: a menudo solo `Desde: MacBook…` (el Mac no aporta metadatos AVRCP útiles).
- Fuente S25 Ultra: `START [5.6]` → PROCESSING + STATUS (attrs 0 título, 1 artista, …) + RESULT; UI muestra `título — artista`.
- Prioridad de proyección: pista BMAP > MediaSession local > nombre de fuente.

Los payloads se validan antes de serializar: CNC `0..10`, espacial `0..2`, EQ `-10..10` y volumen según el máximo informado.

## Lectura tolerante y escritura conservadora

`snapshot()` trata un ERROR de capacidad como ausencia (`null`), pero no oculta
timeouts, framing truncado ni fallos de transporte. Identidad, firmware, batería, EQ, volumen,
multipunto, fuentes y reproducción preservan unknown como `null`; no usan sentinels o defaults
inventados. Una escritura compuesta exige primero todos los campos actuales que debe conservar.

Las mutaciones lanzan `IOException` ante una respuesta BMAP de error. `HeadsetSession` publica primero
una proyección optimista para que la interacción sea instantánea y, en segundo plano, relee solo la
familia afectada (modo, audio settings, volumen, EQ, shortcut, fuentes o playback). Si el valor físico
difiere, gana el dispositivo. Si el write falla, intenta todavía la lectura dirigida porque una
operación parcial puede haber llegado al auricular; si no puede reconciliarla, revierte al último
snapshot confirmado. En ambos casos muestra el error. Un snapshot completo queda reservado para
conexión y refresh explícito.

## Cómo extender el protocolo

1. Añade la dirección una sola vez en el objeto apropiado.
2. Implementa parsing/serialización como función pequeña y determinista.
3. Expón una operación de alto nivel en `BmapClient`.
4. Añade `HeadsetCommand` si la operación cambia estado.
5. Cablea la operación en `HeadsetSession`, no directamente en Compose.
6. Cubre framing, rangos, errores y parsing con `FakeByteTransport`.
7. Marca su evidencia real en `STATUS.md`.

Nunca copies payloads de registros que contengan direcciones o nombres reales a fixtures públicos; usa valores sintéticos como `10:20:30:40:50:60`.
