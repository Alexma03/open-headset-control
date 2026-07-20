# Estrategia de pruebas

## Niveles de evidencia

La documentación usa tres niveles distintos:

1. **Implementado**: existe un camino de código completo.
2. **Probado automáticamente**: una prueba reproducible cubre ese comportamiento con un adapter falso, JVM o Compose.
3. **Confirmado en hardware**: se observó el resultado esperado sobre auriculares reales y una versión concreta de Android/firmware.

Un nivel no implica el siguiente. Actualiza `STATUS.md` cuando obtengas nueva evidencia.

## Pruebas JVM

```powershell
.\gradlew.bat :headset-core:test
```

Cubren actualmente:

- Framing y parsing básico BMAP.
- Round-trip de `AudioSettings`.
- Proyección de un snapshot completo mediante `FakeByteTransport`.
- Payloads de multipunto, conexión/desconexión de fuentes y resultados terminales de pairing/routing.
- Correlación estricta: notificaciones ajenas, PROCESSING y respuestas tardías de otro dispositivo.
- Reconexión de `HeadsetSession` solo cuando la relectura estricta detecta un corte de transporte.
- Proyección optimista inmediata de mutaciones sin activar un estado global de carga.

Al añadir una operación BMAP, prueba respuestas válidas, truncadas, de error y valores límite. Los fixtures deben usar nombres y direcciones sintéticos.

## Build y lint Android

```powershell
.\gradlew.bat test lintDebug assembleDebug
```

Este es el mínimo para cualquier cambio funcional. El APK resultante aparece bajo `app/build/outputs/apk/debug/` y está ignorado por Git.

## Pruebas instrumentadas

```powershell
.\gradlew.bat connectedDebugAndroidTest
```

Las pruebas Compose cubren presencia del producto, ausencia del sheet inactivo, acceso a Apariencia, valores iniciales de EQ y estados conectada/no conectada de las fuentes sin direcciones ni una fuente de audio inferida. No dependen de un casco real.

## Matriz manual de UI

Para cambios de presentación verifica al menos:

| Caso | Claro | Oscuro |
| --- | --- | --- |
| Status bar y navigation bar | Iconos oscuros | Iconos claros |
| Desconectado/conectando/conectado/error | Sí | Sí |
| Pantalla principal y scroll final | Sí | Sí |
| Cada bottom sheet | Sí | Sí |
| Texto grande y controles deshabilitados | Sí | Sí |

## Prueba con hardware

Ejecuta primero operaciones de solo lectura. Para mutaciones, cambia una sola propiedad, espera la relectura del snapshot y confirma el efecto tanto en UI como de forma perceptible o desde otra lectura fiable.

No automatices rutinariamente pairing, routing o cambios de multipoint: pueden interrumpir audio o conexiones activas. Registra únicamente modelo, versiones y resultado; anonimiza cualquier identificador antes de incorporarlo al repositorio.

## CI

`.github/workflows/android.yml` ejecuta tests, lint y ensamblado en cada push a `main` y en pull requests. CI no sustituye las pruebas instrumentadas ni la validación Bluetooth física.
