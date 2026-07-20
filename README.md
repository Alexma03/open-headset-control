# Open Headset Control

Aplicación Android de código abierto para controlar directamente unos **Bose QuietComfort Ultra Headphones (2nd Gen)** mediante Bluetooth Classic y BMAP, sin cuenta, nube ni telemetría.

> [!IMPORTANT]
> Open Headset Control es un proyecto comunitario no oficial. No está afiliado, respaldado ni mantenido por Bose Corporation.

## Funciones

- Conexión directa a dispositivos previamente emparejados mediante RFCOMM/SPP.
- Lectura de batería, nombre, firmware y estado del dispositivo.
- Volumen y selección de fuente.
- Modos Quiet, Aware, Immersion y Cinema.
- Control de cancelación de ruido, viento y audio inmersivo.
- Ecualizador y accesos directos compatibles con el dispositivo.
- Interfaz adaptativa construida con Jetpack Compose y Material 3.
- Temas claro, oscuro y automático con barras del sistema accesibles.
- Reconexión automática al último dispositivo utilizado.

Algunas opciones dependen de las capacidades y del firmware de los auriculares. Consulta el [estado de implementación](docs/STATUS.md): no todos los comandos escritos están validados todavía sobre todas las versiones de hardware y la calibración avanzada continúa en desarrollo.

## Arquitectura

| Módulo | Responsabilidad |
| --- | --- |
| `:headset-core` | Protocolo BMAP, transporte, modelos de estado y sesión reutilizable. |
| `:app` | Adaptador Android Bluetooth, persistencia local e interfaz Compose. |

La lógica del dispositivo se mantiene separada de Android mediante `ByteTransport`, `DeviceDirectory` y `HeadsetSession`. Esto permite probar el protocolo en la JVM y deja abierta la posibilidad de añadir otros clientes en el futuro.

## Documentación

- [Arquitectura](docs/ARCHITECTURE.md)
- [Protocolo y transporte](docs/PROTOCOL.md)
- [Desarrollo local](docs/DEVELOPMENT.md)
- [Estrategia de pruebas](docs/TESTING.md)
- [Estado, limitaciones y roadmap](docs/STATUS.md)
- [Instrucciones para agentes de código](AGENTS.md)
- [Decisiones de arquitectura](docs/decisions/)

## Requisitos

- Android 8.0 (API 26) o posterior.
- Auriculares compatibles previamente emparejados desde los ajustes de Android.
- JDK 17 y Android SDK 36 para compilar.

La app solicita `BLUETOOTH_CONNECT` en Android 12 o posterior y los permisos Bluetooth heredados hasta Android 11. No declara permiso de Internet.

## Compilar

En Windows:

```powershell
.\gradlew.bat assembleDebug
```

En macOS o Linux:

```bash
./gradlew assembleDebug
```

El APK se genera en `app/build/outputs/apk/debug/app-debug.apk`. Para instalarlo con ADB:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Verificación

```bash
./gradlew test lintDebug assembleDebug
```

Con un dispositivo Android conectado:

```bash
./gradlew connectedDebugAndroidTest
```

## Tecnologías

- Kotlin 2.3
- Jetpack Compose y Material 3
- Android Gradle Plugin 9
- Kotlin Coroutines y Flow
- Pruebas JVM e instrumentadas de Compose

## Privacidad y alcance

Open Headset Control se comunica localmente con dispositivos Bluetooth ya emparejados. No requiere una cuenta, no contiene credenciales, no recopila analítica y no envía información a Internet.

Este repositorio contiene únicamente el código fuente original de la aplicación y su documentación de desarrollo. No distribuye aplicaciones, recursos propietarios ni código descompilado de Bose.

## Contribuir

Los informes de errores y propuestas son bienvenidos. Incluye la versión de Android, el modelo y firmware de los auriculares y los pasos para reproducir el problema, pero elimina direcciones Bluetooth y cualquier otro identificador personal antes de publicar registros.

## Licencia

Publicado bajo la [licencia MIT](LICENSE). Bose, QuietComfort y sus logotipos son marcas de sus respectivos propietarios.
