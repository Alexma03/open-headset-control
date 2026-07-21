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
- Buffering incremental, correlación y terminalidad de intercambios BMAP.
- Round-trip de `AudioSettings`.
- Proyección de un snapshot completo mediante `FakeByteTransport`.
- Mutaciones optimistas con confirmación, reconciliación y rollback.
- Traducción y proyección de `DefaultHeadsetControlShell`.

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

Las pruebas Compose cubren presencia del producto, ausencia del sheet inactivo, acceso a Apariencia y valores iniciales de EQ. Amplíalas para navegación, semántica y regresiones visuales de comportamiento; no dependen de un casco real.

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

Ejecuta primero operaciones de solo lectura. Para mutaciones, cambia una sola propiedad, comprueba
que la UI responde de inmediato, espera la confirmación dirigida y verifica que el valor final coincide
tanto en UI como de forma perceptible o desde otra lectura fiable. Prueba también un fallo para
confirmar rollback y error visible.

No automatices rutinariamente pairing, routing o cambios de multipoint: pueden interrumpir audio o conexiones activas. Registra únicamente modelo, versiones y resultado; anonimiza cualquier identificador antes de incorporarlo al repositorio.

## CI

`.github/workflows/android.yml` ejecuta tests, lint y ensamblado en cada push a `main` y en pull requests. CI no sustituye las pruebas instrumentadas ni la validación Bluetooth física.
