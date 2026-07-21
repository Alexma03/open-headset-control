# 0004 — Sesión BMAP en segundo plano

- Estado: aceptada
- Fecha: 2026-07-21

## Contexto

Cerrar la Activity destruía el `ViewModel` y con él el socket RFCOMM, forzando reconexión aunque el proceso siguiera vivo. Además se quiere abrir BMAP al conectar los cascos Classic y mantener controles rápidos (modo/ANC) con pantalla apagada.

## Decisión

1. `HeadsetRuntime` en `Application` posee `HeadsetSession`; el ViewModel solo observa.
2. Con “Segundo plano” activo, un FGS `connectedDevice` mantiene el proceso y publica una notificación `MediaStyle` + `MediaSession` con custom actions (sin fingir playback).
3. `CompanionDeviceService` + presence Classic (API 31+) conecta/desconecta BMAP al ACL connect/disconnect tras asociación Companion.
4. `connect()` es idempotente si el transporte sigue vivo.

## Consecuencias

- Reabrir la app sin matar el proceso reutiliza la sesión SPP.
- Hay notificación visible mientras BMAP está up (requisito FGS).
- Presence automática requiere Android 12+ y vínculo Companion explícito.
- Validación en hardware pendiente antes de marcarla como confirmada.
