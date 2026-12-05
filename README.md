# BestOption (BO2)

App Flutter para Android que lee ofertas de DiDi/Uber en pantalla (OCR con ML Kit), muestra un
overlay con distancia, proximidad y COP/km, resuelve barrio/comuna/zona de Cali y puede aceptar
automáticamente el diálogo **"Seguir aceptando solicitudes"** de DiDi Conductor.

## Ejecución

```bash
flutter pub get
flutter run -d R5CTC23SPTK            # Samsung conectado
cd android && ./gradlew.bat :app:testDebugUnitTest   # tests Kotlin
flutter analyze
```

## Permisos

- **Mostrar sobre otras apps** (`SYSTEM_ALERT_WINDOW`): overlay flotante.
- **Accesibilidad** (BestOption en Ajustes > Accesibilidad): necesario para el auto-click.
  Se desactiva tras cada reinstalación.
- **Grabación de pantalla** (`MediaProjection`): necesaria para el OCR; se concede al iniciar el servicio.

## Funciones

- Overlay con Inicio/Destino, comuna coloreada (rojo/naranja/verde), zona y COP/km.
- Auto-click de "Seguir aceptando solicitudes" con zona de click manual configurable.
- Registro offline de ofertas (JSONL) con interruptor **Guardar registros**.
- El auto-click solo actúa mientras la sesión de overlay está activa y se detiene al cerrar la app.

Los detalles de arquitectura y decisiones están en `NOTAS.md`.
