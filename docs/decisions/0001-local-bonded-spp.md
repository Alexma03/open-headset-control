# 0001 — Control local mediante bonded RFCOMM/SPP

- Estado: aceptada
- Fecha: 2026-07-20

## Contexto

La app necesita un canal bidireccional predecible hacia unos auriculares ya emparejados. Basar la sesión principal en discovery BLE añade permisos, estados transitorios y comportamiento dependiente del OEM que no aporta valor después del emparejamiento.

## Decisión

Enumerar dispositivos Bluetooth bonded y abrir BMAP mediante RFCOMM/SPP. La conexión intenta el UUID estándar SPP y mantiene un fallback específico del modelo actual.

## Consecuencias

- La app no necesita `BLUETOOTH_SCAN` para su camino principal.
- El emparejamiento inicial se realiza en Ajustes de Android.
- La compatibilidad depende de que el dispositivo exponga BMAP sobre SPP.
- Los fallbacks específicos deben permanecer encapsulados en `SppTransport`.
