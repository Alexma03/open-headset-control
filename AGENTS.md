# AGENTS.md

Estas instrucciones se aplican a todo el repositorio.

## Objetivo

Open Headset Control es una app Android local y no oficial para controlar auriculares compatibles mediante Bluetooth Classic, RFCOMM/SPP y BMAP. El objetivo principal es una experiencia fiable, privada y Material 3 sin depender de una cuenta o servicio remoto.

Lee antes de modificar código:

1. `README.md`
2. `docs/ARCHITECTURE.md`
3. `docs/STATUS.md`
4. `docs/PROTOCOL.md` si el cambio toca Bluetooth o BMAP
5. `docs/TESTING.md` antes de verificar

## Reglas no negociables

- No publiques direcciones Bluetooth, IP, nombres de equipos, identificadores de sesión, tokens ni registros sin anonimizar.
- No añadas APK, recursos, código descompilado ni otros artefactos propietarios de Bose.
- No añadas permiso de Internet, telemetría o una cuenta remota sin una decisión explícita del mantenedor.
- Mantén `research/`, `local.properties`, builds y documentación privada fuera de Git.
- No presentes una función como validada en hardware solo porque compile o pase con `FakeByteTransport`; actualiza `docs/STATUS.md` con el nivel real de evidencia.
- No envíes comandos físicos destructivos o de vinculación —emparejar, cambiar fuente o multipoint— durante una prueba rutinaria sin autorización explícita.

## Diseño del código

Usa este vocabulario de forma consistente: **module**, **interface**, **implementation**, **seam** y **adapter**.

- `HeadsetSession` es el módulo profundo que posee conexión, estado y mutaciones.
- `DeviceDirectory` es el seam para descubrir dispositivos emparejados y abrir transportes.
- `ByteTransport` es el seam de bytes. `SppTransport` es su adapter Android y `FakeByteTransport` el adapter de pruebas.
- `HeadsetControlShell` es el seam de presentación; proyecta estado de dominio a `ShellModel` y recibe `ShellIntent`.
- Compose renderiza `ShellModel` y emite intents. No debe construir paquetes BMAP ni abrir sockets.
- `BmapClient` concentra direcciones, payloads y semántica BMAP. No dupliques bytes del protocolo en UI o adapters Android.

Coloca un cambio en el módulo que pueda ocultar más complejidad a sus callers. Evita capas de paso directo y seams hipotéticos sin un segundo adapter real.

## Convenciones de implementación

- Kotlin y Compose son la fuente de verdad; respeta el estilo existente y usa nombres descriptivos.
- El trabajo bloqueante de Bluetooth debe ejecutarse en el dispatcher de I/O de `HeadsetSession`.
- El estado observable se publica mediante `StateFlow`; no mantengas una segunda copia del estado del dispositivo en Compose.
- Conserva valores desconocidos como `null` cuando sea posible; no inventes compatibilidad o capacidades.
- Valida rangos en el módulo de protocolo antes de serializar.
- Los errores de transporte deben terminar en un estado visible y recuperable, no en una excepción de UI.
- No cambies el namespace heredado `com.example.bosealexcontrol` como efecto secundario de otra tarea; requiere una migración independiente.

## Verificación mínima

Para cambios de documentación: revisa enlaces y `git diff --check`.

Para lógica JVM o protocolo:

```powershell
.\gradlew.bat :headset-core:test
```

Para UI o Android:

```powershell
.\gradlew.bat test lintDebug assembleDebug
```

Para cambios de interacción, tema o barras del sistema, ejecuta además las pruebas instrumentadas y comprueba manualmente claro y oscuro en un dispositivo:

```powershell
.\gradlew.bat connectedDebugAndroidTest
```

Actualiza las pruebas, `docs/STATUS.md` y la decisión correspondiente cuando cambie una interface, una invariante o el nivel de soporte.

## Criterio de terminado

Un cambio está terminado cuando el comportamiento solicitado funciona, la verificación proporcional pasa, no aparecen datos privados en el diff y la documentación distingue claramente entre implementado, probado automáticamente y confirmado sobre hardware.
