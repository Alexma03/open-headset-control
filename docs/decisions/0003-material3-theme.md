# 0003 — Presentación Material 3 con temas explícitos

- Estado: aceptada
- Fecha: 2026-07-20

## Contexto

La primera interfaz técnica no comunicaba jerarquía ni estado con claridad y el modo claro tenía contraste incorrecto en status/navigation bars. La aplicación necesita una identidad propia sin copiar la interfaz oficial.

## Decisión

Usar Compose Material 3, una home basada en producto y controles, bottom sheets para ajustes, y tres preferencias de tema: sistema, claro y oscuro. Las barras del sistema se actualizan con el contraste correspondiente a la paleta efectiva.

## Consecuencias

- Los composables consumen colores semánticos de `MaterialTheme`.
- Todo cambio visual se revisa al menos en claro y oscuro.
- La preferencia se persiste localmente.
- El estado de presentación vive en `ShellModel`; Compose permanece declarativo.
