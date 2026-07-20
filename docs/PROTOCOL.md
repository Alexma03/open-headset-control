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

El tamaño máximo del payload producido por `BmapProtocol.packet` es 255 bytes. `parseAll` acepta varias respuestas concatenadas y deja de parsear ante una trama incompleta; no debe interpretar bytes truncados como una respuesta válida.

Los operadores implementados incluyen GET, SET, SETGET, STATUS, ERROR, START, RESULT y PROCESSING. `BmapClient.request` solo acepta respuestas con el mismo fblock y function; una notificación ajena no se usa como fallback ni se presenta como confirmación.

## Modelo de transacción

`ByteTransport.sendRecv` representa una solicitud y su respuesta. `SppTransport` protege el stream con un lock para evitar que dos coroutines mezclen bytes. La lectura inicial tiene timeout y ciertas funciones con múltiples paquetes usan `drain = true` durante una ventana corta.

No conviertas este modelo en llamadas paralelas sin añadir primero correlación y buffering explícitos.

## Direcciones conocidas

`WolverineAddrs` centraliza los pares fblock/function usados por el modelo objetivo. No dupliques estos números fuera de `BmapProtocol.kt`.

Las operaciones actuales cubren:

- Identidad, firmware y batería.
- Modo y ajustes de audio.
- EQ, volumen, multipoint y shortcut.
- Lista de dispositivos, conexión/desconexión de fuentes, fuente activa, routing y modo pairing.

La lista conserva por separado el flag de conexión comunicado por el auricular y
la última fuente indicada por `AudioManagement.Source`. Esta última señal no se
presenta en la UI como “activa” o “reproduciendo”: puede quedar obsoleta y no
demuestra que exista streaming en ese instante.

La conexión y desconexión usan operaciones distintas de DeviceManagement. Connect
incluye un byte selector antes de la dirección; Connect y Disconnect pueden acusar
recibo con PROCESSING, por lo que `HeadsetSession` espera y relee estrictamente la
lista antes de publicar el estado. Pairing y routing sí exigen una respuesta
terminal. Si la mutación corta SPP, la sesión conserva el snapshot anterior y
reabre el transporte antes de releer. La hoja de fuentes refresca automáticamente
la conectividad mientras permanece expandida y no incluye un botón manual.

La función de routing permanece implementada en el módulo de protocolo, pero no se
expone como selector de audio: en el firmware probado no produjo una confirmación
fiable. Con dos fuentes conectadas, la interfaz explica la conmutación normal de
Multipoint: pausar una reproducción e iniciar la otra.

Los índices de escritura expuestos para modos se limitan a Quiet, Aware e
Immersion. Cinema se reconoce si aparece en una lectura, pero no se escribe
hasta disponer de una consulta fiable de capacidades por firmware. Los índices
desconocidos se conservan como desconocidos en vez de inventar nombres.

Los payloads se validan o limitan antes de serializar: CNC `0..10`, espacial `0..2`, EQ `-10..10` y volumen según el máximo informado.

### Estado de Multipoint

En el firmware objetivo, `Settings.Multipoint` devuelve un byte de flags. Los
valores observados son `0x06` al estar desactivado y `0x07` al estar activado;
por tanto el estado es el bit `0x01`. Los bits restantes son capacidades/flags
que permanecen presentes y no deben interpretarse como el valor del toggle.

### Escala de volumen

El firmware objetivo informa una escala BMAP `0..31`, mientras que Android usa
`0..30`. `BmapClient` oculta esa diferencia a sus callers: publica `0..30` y
traduce a BMAP sólo en el límite del protocolo. El silencio se conserva como
`0 ↔ 0`; para valores distintos de cero se aplica `Android + 1 ↔ BMAP`.

En hardware se comprobaron de forma reversible `18/30 ↔ 19/31`,
`17/30 ↔ 18/31` y `0/30 ↔ 0/31`. El extremo máximo sólo está cubierto por
pruebas automáticas y no debe presentarse como validado físicamente.

## Lectura tolerante y escritura conservadora

`snapshot()` trata cada lectura secundaria de forma independiente: una capacidad ausente produce `null` o una colección vacía sin perder todo el snapshot. Identidad, firmware y batería también tienen valores seguros si una consulta falla.

Las mutaciones lanzan `IOException` ante una respuesta BMAP de error. `HeadsetSession` proyecta
la intención inmediatamente para que la presentación no dependa de la latencia del firmware,
pero serializa escritura y confirmación y vuelve a leer el dispositivo como fuente de verdad.
Una confirmación antigua no puede ocultar una intención posterior todavía pendiente.

## Cómo extender el protocolo

1. Añade la dirección una sola vez en el objeto apropiado.
2. Implementa parsing/serialización como función pequeña y determinista.
3. Expón una operación de alto nivel en `BmapClient`.
4. Añade `HeadsetCommand` si la operación cambia estado.
5. Cablea la operación en `HeadsetSession`, no directamente en Compose.
6. Cubre framing, rangos, errores y parsing con `FakeByteTransport`.
7. Marca su evidencia real en `STATUS.md`.

Nunca copies payloads de registros que contengan direcciones o nombres reales a fixtures públicos; usa valores sintéticos como `10:20:30:40:50:60`.
