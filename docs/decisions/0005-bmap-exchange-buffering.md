# 0005 — Intercambio BMAP con buffering incremental

- Estado: aceptada
- Fecha: 2026-07-21

## Contexto

`ByteTransport.sendRecv(..., drain)` obligaba a cada operación a conocer ventanas temporales del
stream. `SppTransport` dormía antes de leer, descartaba bytes pendientes y devolvía lo acumulado en
una ventana fija. Una trama fragmentada o tardía podía perderse y una notificación no correlacionada
podía confundirse con una respuesta.

## Decisión

`ByteTransport` es un seam de chunks: conecta, escribe y lee bytes con timeout. `BmapExchange` es el
module profundo que serializa transacciones, conserva sufijos parciales, correlaciona por
fblock/function y completa por primera respuesta, quietud o RESULT/ERROR. Los paquetes no
correlacionados se conservan como eventos no solicitados.

`BmapClient` expresa la terminalidad de sus intercambios, pero no controla sleeps, drains ni el
buffer del stream. `SppTransport` queda como adapter RFCOMM y `FakeByteTransport` como adapter de
pruebas fragmentables.

## Consecuencias

- Los frames partidos entre varios reads se reconstruyen sin depender de un sleep inicial.
- No se descartan bytes antes de cada write.
- La correlación y los timeouts tienen una única locality y se prueban sin Android.
- `SppTransport` aún usa polling breve sobre `InputStream.available()`; debe revalidarse en hardware.
- Una futura entrega reactiva de eventos espontáneos puede construirse sobre la cola conservada sin
  cambiar los adapters de bytes.
