# Bluetooth, Android y funciones Bose: investigación oficial

Fecha de consulta: **2026-07-20**.

## Alcance

Este documento contrasta las funciones objetivo con documentación primaria de Android, AOSP, Bluetooth SIG y Bose. No documenta payloads BMAP, ingeniería inversa de la aplicación oficial ni recursos gráficos propietarios.

La conclusión principal es que hay que modelar por separado cuatro hechos: un dispositivo puede estar **bonded** (emparejado y guardado), tener un enlace ACL, tener uno o varios perfiles conectados y ser la ruta A2DP activa. Ninguno de esos estados implica automáticamente los demás.

## Bonded, conectado, activo y reproduciendo

- [`BluetoothAdapter.getBondedDevices()`](https://developer.android.com/reference/android/bluetooth/BluetoothAdapter#getBondedDevices()) devuelve el conjunto de dispositivos emparejados. Es un inventario de relaciones guardadas, no una lista de conexiones actuales.
- La conexión se consulta por perfil con [`BluetoothProfile.getConnectedDevices()`](https://developer.android.com/reference/android/bluetooth/BluetoothProfile#getConnectedDevices()) o `getConnectionState()`. En A2DP, [`BluetoothA2dp`](https://developer.android.com/reference/android/bluetooth/BluetoothA2dp) permite enumerar los dispositivos conectados y consultar `isA2dpPlaying(device)`.
- [`BluetoothDevice.ACTION_ACL_CONNECTED`](https://developer.android.com/reference/android/bluetooth/BluetoothDevice#ACTION_ACL_CONNECTED) solo informa de un enlace ACL de bajo nivel. La propia documentación recomienda observar el broadcast del perfil, por ejemplo `BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED`, para verificar A2DP.
- “A2DP conectado”, “A2DP activo para routing” y “A2DP reproduciendo ahora” son estados distintos. AOSP mantiene un dispositivo activo y contiene `BluetoothA2dp.getActiveDevice/setActiveDevice`, pero son interfaces ocultas/de sistema, no parte utilizable del SDK público ordinario ([fuente AOSP](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/57b823f4f7/framework/java/android/bluetooth/BluetoothA2dp.java)).

### Consecuencia para Open Headset Control

Con `BLUETOOTH_CONNECT`, una app normal puede mostrar:

1. dispositivos bonded del teléfono;
2. dispositivos conectados al perfil A2DP de **este teléfono**;
3. si un A2DP concreto está reproduciendo, mientras existe streaming;
4. el estado de su propio socket RFCOMM.

Esto no permite conocer desde Android qué otro teléfono está conectado simultáneamente al auricular. Esa información debe proceder del propio auricular mediante una función documentada por Bose o el canal vendor ya soportado. Tampoco existe una API pública y portable para forzar el dispositivo A2DP multimedia activo. [`AudioManager.setCommunicationDevice`](https://developer.android.com/reference/android/media/AudioManager#setCommunicationDevice(android.media.AudioDeviceInfo)) selecciona rutas de **comunicación** (llamadas de voz o vídeo), no la salida A2DP general de música.

## Multipoint y selección de fuente

Bluetooth A2DP, AVRCP, RFCOMM y SPP definen perfiles y protocolos interoperables, pero no imponen un límite universal de “N teléfonos simultáneos” a todos los auriculares. El límite depende del producto, el firmware, los perfiles activos y ambos extremos. AOSP incluso trata el máximo de dispositivos de audio conectados como configuración de la plataforma y mantiene por separado un dispositivo activo ([servicio A2DP de AOSP](https://android.googlesource.com/platform/packages/apps/Bluetooth/+/master/src/com/android/bluetooth/a2dp/A2dpService.java)). El routing combinado de Android 12 también usa APIs privilegiadas y describe rutas del teléfono; no aumenta la capacidad del auricular ([AOSP, combined audio routing](https://source.android.com/docs/core/audio/combined-audio-routing)).

Para los **QuietComfort Ultra Headphones (2nd Gen)**, Bose declara Bluetooth Core 5.4 y multipoint con **dos dispositivos fuente conectados simultáneamente** ([anuncio oficial](https://www.bose.com/pressroom/bose-unveils-the-next-generation-of-the-quietcomfort-ultra-headphones), apartado “Connectivity”). Por tanto:

- no hay base oficial para intentar conectar tres o más fuentes a este modelo;
- Android no puede elevar por sí mismo el límite del headset;
- cambiar cuál de las dos fuentes entrega audio es comportamiento del producto, no una operación A2DP pública genérica para una app de terceros;
- cualquier acción de routing o pairing debe considerarse sensible porque interrumpe audio o conexiones.

La mejora segura es representar `bondedDevices`, conexiones que el headset comunica, fuente activa informada por el headset y `isA2dpPlaying` local como señales distintas, sin inferir una de otra.

### Observación manual de la aplicación oficial

En una prueba controlada sobre el teléfono de laboratorio, la pantalla oficial de
conexiones mostró un interruptor general de Multipoint y un interruptor por cada
fuente recordada. No ofreció un selector separado de “fuente de audio activa”. Al
activar el interruptor del ordenador, el auricular pasó a informar dos fuentes
conectadas y el audio del ordenador quedó disponible. El estado “Conectado” que
mostraba el sistema operativo del ordenador no bastó por sí solo para que el
auricular lo contase como conexión Multipoint.

Esta observación justifica que Open Headset Control copie la semántica, no la
apariencia: interruptores de conexión, actualización automática y una explicación
de que el audio se alterna al pausar una fuente y reproducir en la otra.

## Volumen y AVRCP Absolute Volume

AVRCP Absolute Volume sincroniza el volumen entre source y sink. AVRCP 1.6.3 representa el volumen absoluto en 7 bits (`0x00` a `0x7F`), incluye `SetAbsoluteVolume` y notificaciones para mantener ambos extremos coordinados ([Bluetooth SIG, AVRCP 1.6.3](https://files.bluetooth.com/wp-content/uploads/dlm_uploads/2024/10/AVRCP_v1.6.3.pdf)). AOSP integra esa sincronización con el volumen del sistema cuando el dispositivo declara soporte ([servicios Bluetooth de AOSP](https://source.android.com/docs/core/connect/bluetooth/services) y [gestor AVRCP de AOSP](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/42338891fb61e46b7ea096c2c529771e9f5cf838/android/app/src/com/android/bluetooth/avrcp/AvrcpVolumeManager.java)).

Esto no equivale necesariamente al parámetro de volumen DSP expuesto por el control vendor del auricular. Si se conservan ambos caminos, deben compararse con lecturas posteriores y evitar una segunda fuente de verdad optimista. La app puede usar las APIs públicas de volumen de Android para el stream local; no debería invocar flags internos AVRCP ni asumir que un valor vendor tiene la misma escala `0..127`.

## RFCOMM y SPP

RFCOMM proporciona un transporte serie orientado a conexión; SPP describe la emulación de un puerto serie sobre ese transporte ([Bluetooth SIG, RFCOMM](https://www.bluetooth.com/specifications/specs/rfcomm-1-1/) y [Serial Port Profile 1.2](https://www.bluetooth.com/specifications/specs/serial-port-profile-1-2/)). Ninguno define semántica de modos Bose, ANC, EQ, Immersive Audio o sources.

Android ofrece [`BluetoothDevice.createRfcommSocketToServiceRecord(UUID)`](https://developer.android.com/reference/android/bluetooth/BluetoothDevice#createRfcommSocketToServiceRecord(java.util.UUID)): realiza lookup SDP, y la variante segura autentica y cifra el enlace. La documentación menciona el UUID SPP conocido `00001101-0000-1000-8000-00805F9B34FB`. [`BluetoothSocket`](https://developer.android.com/reference/android/bluetooth/BluetoothSocket) expone streams bloqueantes, por lo que el I/O debe permanecer fuera del hilo principal y serializado, como ya exige `HeadsetSession`.

SPP autoriza un canal interoperable, pero no valida comandos vendor. Un socket conectado solo demuestra transporte; una respuesta sintácticamente válida tampoco demuestra que una mutación sea segura en todos los firmwares.

## Permisos y límites de una app Android

Desde Android 12 (API 31), las operaciones con dispositivos ya emparejados requieren el permiso runtime `BLUETOOTH_CONNECT`; el discovery requiere `BLUETOOTH_SCAN`, y anunciar requiere `BLUETOOTH_ADVERTISE` ([Android Developers, permisos Bluetooth](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions)). Para el flujo actual bonded + RFCOMM no es necesario añadir scan si no se incorpora discovery.

`BLUETOOTH_PRIVILEGED` está marcado explícitamente como no destinado a aplicaciones de terceros ([referencia de permisos](https://developer.android.com/reference/android/Manifest.permission#BLUETOOTH_PRIVILEGED)). Esto afecta a operaciones como políticas de conexión y selección interna del active device.

### Qué cambia —y qué no— con root

Root y ADB son útiles en un dispositivo de laboratorio para observación (`dumpsys`, logs anonimizados, inspección de estados y pruebas controladas), pero **no convierten automáticamente el APK en app de sistema ni le conceden permisos signature/privileged**.

Android restringe interfaces no SDK desde API 28; las excepciones principales son apps firmadas con la platform key y determinadas apps de la imagen del sistema ([restricciones de interfaces no SDK](https://developer.android.com/guide/app-compatibility/restrictions-non-sdk-interfaces)). Una app privilegiada debe instalarse en `priv-app` y tener sus permisos `signature|privileged` allowlisted en la misma partición ([AOSP, privileged permission allowlist](https://source.android.com/docs/core/permissions/perms-allowlist)). Esa conversión es específica de una ROM/dispositivo y no es una arquitectura distribuible para esta aplicación.

En un teléfono de pruebas se puede relajar temporalmente la política de hidden APIs, pero sigue siendo una dependencia OEM/inestable, no una API de producto. La aplicación debe basarse en SDK público y en el canal directo del headset; las observaciones root sirven como evidencia diagnóstica, no como comportamiento requerido en producción.

## Funciones oficiales de Bose para el modelo objetivo

Las siguientes afirmaciones proceden del [manual oficial multilingüe de QuietComfort Ultra Headphones (2nd Gen)](https://assets.bose.com/content/dam/Bose_DAM/Web/consumer_electronics/global/products/headphones/qcuh2-headphonearn/pdfs/897194_OG_QCUH2-HEADPHONEARN_ML.pdf), la [página oficial del producto](https://www.bose.com/p/headphones/bose-quietcomfort-ultra-headphones-2nd-gen/QCUH2-HEADPHONEARN.html) y el [anuncio oficial de Bose](https://www.bose.com/pressroom/bose-unveils-the-next-generation-of-the-quietcomfort-ultra-headphones):

- Los modos combinan ajustes de noise cancellation e Immersive Audio. Bose ofrece Quiet, Aware e Immersion, además de modos personalizados; Cinema Mode es nuevo en esta generación.
- Quiet usa cancelación máxima. Aware deja entrar sonido exterior; ActiveSense ajusta dinámicamente la cancelación ante picos de ruido. Bose afirma que el algoritmo de esta generación hace esas transiciones más suaves.
- Immersive Audio puede estar en `Still`, `Motion` u `Off`. Cambiar de modo puede cambiar a la vez Immersive Audio y noise cancellation; el shortcut puede variar Immersive Audio temporalmente sin cambiar el ajuste ANC del modo.
- Cinema Mode espacializa y equilibra ambiente y diálogo para vídeo y contenido hablado.
- La app Bose permite ajustar ANC manualmente o apagarlo por completo, crear modos personalizados, configurar shortcuts, gestionar conexiones Bluetooth y ajustar EQ.
- Bose describe el EQ como ajustable y su material de pruebas especifica un **EQ de tres bandas**. No publica en esas páginas el protocolo, escala serializada ni garantía de que bandas adicionales sean compatibles.
- La tira táctil controla el volumen; mantenerla pulsada puede ejecutar un shortcut configurable.
- El modelo admite SBC, AAC y aptX Adaptive, además de USB-C audio a 16-bit/44,1 kHz o 48 kHz con fuentes compatibles.

### Wind Block

La documentación oficial de producto de Bose para la familia QC Ultra describe Wind Block como parte configurable de un modo: silencia los micrófonos exteriores usados para noise cancellation para evitar respuestas molestas ante ráfagas, sin silenciar los micrófonos destinados a captar voz durante llamadas ([FAQ oficial de QuietComfort Ultra Headphones](https://www.bose.com/p/headphones-sets/SET-QCUH-QCUH.html), apartados “What are modes?” y “What is Wind Block?”). Para 2nd Gen, el manual confirma que los modos personalizados combinan control de ruido/`wind block` e Immersive Audio.

No debe confundirse Wind Block de escucha con reducción de viento del uplink de llamadas: pueden usar micrófonos y procesamiento distintos.

## Límites de expansión segura

Los estándares permiten añadir observabilidad y controles Android interoperables, pero no inventar capacidades del firmware Bose. Son extensiones razonables:

- separar bonded, ACL, conexión A2DP, reproducción A2DP, RFCOMM y fuente reportada por el headset;
- mostrar codec/ruta cuando exista una API pública con evidencia suficiente, conservando desconocidos como `null`;
- observar broadcasts de perfil y refrescar el snapshot en vez de mantener una copia en Compose;
- mejorar la sincronización con volumen Android sin reemplazar el estado del dispositivo por una suposición local.

No son extensiones justificadas por los estándares:

- aumentar el multipoint Bose por encima de dos;
- forzar el active A2DP mediante reflexión/hidden APIs en una app distribuible;
- tratar SPP como especificación de ANC, EQ, modos o routing;
- escribir valores fuera de rangos ya validados o probar comandos desconocidos “a ver qué ocurre”.

## Protocolo de investigación recomendado

1. Empezar por observación pasiva: broadcasts, APIs públicas, `dumpsys` y lecturas BMAP ya conocidas.
2. Anonimizar antes de guardar: direcciones Bluetooth, nombres de host, identificadores, cuentas y sesiones.
3. Cambiar una sola propiedad reversible cada vez y releer el estado desde el headset.
4. No automatizar pairing, source switching, firmware update ni multipoint durante pruebas rutinarias.
5. No escribir payloads desconocidos, valores fuera de rango, memoria persistente o comandos de servicio/fábrica.
6. Distinguir en `STATUS.md` entre observado en la app oficial, implementado, probado con fake y confirmado sobre hardware.

No hay evidencia en las fuentes públicas citadas de que los controles normales documentados (modos, EQ, volumen o selección de una fuente existente) puedan brickear el producto. El riesgo aparece al enviar comandos vendor desconocidos, corromper actualizaciones o modificar almacenamiento/firmware. Root en el teléfono no reduce ese riesgo y no concede root en el auricular.
