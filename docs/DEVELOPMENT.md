# Desarrollo

## Preparación

Necesitas JDK 17, Android SDK 36 y un dispositivo o emulador solo para pruebas instrumentadas. `local.properties` es local y nunca debe subirse.

```powershell
git clone https://github.com/Alexma03/open-headset-control.git
cd open-headset-control
.\gradlew.bat assembleDebug
```

En macOS/Linux sustituye `gradlew.bat` por `./gradlew`.

## Flujo recomendado

1. Lee `AGENTS.md`, `ARCHITECTURE.md` y `STATUS.md`.
2. Localiza la interface afectada antes de editar su implementation.
3. Añade o adapta una prueba en el seam más cercano.
4. Implementa el cambio manteniendo Bluetooth fuera del hilo principal.
5. Ejecuta la verificación proporcional de `TESTING.md`.
6. Revisa el diff buscando datos personales y archivos generados.
7. Actualiza documentación si cambia comportamiento, soporte o una decisión.

## Ejecución en un dispositivo real

1. Empareja los auriculares desde Ajustes de Android.
2. Instala el APK debug con `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
3. Concede Nearby devices/Bluetooth cuando Android lo solicite.
4. Selecciona el dispositivo bonded dentro de la app.
5. Valida primero conexión y lecturas antes de probar escrituras.

No es necesario root para ejecutar la aplicación. No publiques salidas completas de `adb`, `logcat` o dumps UI: suelen contener direcciones, nombres de equipos y otros identificadores.

## Material 3 y temas

- Usa exclusivamente colores semánticos de `MaterialTheme.colorScheme` desde UI.
- Añade cualquier token de paleta en `theme/Color.kt` y asígnalo en `Theme.kt`.
- Prueba sistema, claro y oscuro. Claro debe usar iconos oscuros en status/navigation bars; oscuro, iconos claros.
- Mantén contraste legible para texto, iconos, estados deshabilitados y superficies superpuestas.
- Conserva edge-to-edge y aplica insets donde la UI no deba quedar detrás de barras del sistema.
- Añade content descriptions a controles que no tengan etiqueta textual suficiente.

## Dependencias

Las versiones están centralizadas en `gradle/libs.versions.toml`. Justifica una dependencia nueva: esta app pretende conservar un build pequeño, local y auditable.

## Publicación segura

Antes de preparar un commit público:

```powershell
git status --short
git diff --check
git diff --cached --check
```

Comprueba que no se incluyen `research/`, `docs` privados, `local.properties`, APKs, builds, MAC, IP, nombres personales o credenciales. No uses datos reales en tests.
