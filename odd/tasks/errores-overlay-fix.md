# Feature: arreglar overlay (errores/) + auto-aceptar "Seguir aceptando"

## Specs

S1. Cuando el OCR parte la dirección en dos líneas y la comuna queda sola en la segunda
("Parada de Autobús Cl 62A entre Kr 1B4 y 1B5," / "Comuna 5"), el overlay debe mostrar
la dirección con su zona (p.ej. "… · Norte"), no la dirección sin zona ni "—".

S2. El overlay no debe mostrarse con "—" en las direcciones mientras el OCR aún no tuvo
tiempo de leerlas: debe esperar a tener al menos una dirección (pickup o destino) antes
de hacerse visible.

S3. Cuando aparezca la pantalla de DiDi Conductor "Has rechazado varias solicitudes
seguidas" con el botón naranja "Seguir aceptando solicitudes", la app debe presionarlo
automáticamente. Requiere que el usuario active el servicio de accesibilidad de
BestOption en Ajustes > Accesibilidad.

S4. Los cambios deben pasar `flutter analyze` y `:app:testDebugUnitTest`.

## Tasks

- T1 (fix): concatenar comuna de línea vecina en `findAddressBelow` + test.
- T2 (fix): no mostrar overlay hasta tener al menos una dirección.
- T3 (feat): AccessibilityService que detecta "Seguir aceptando solicitudes" y hace click.
- T4 (docs): NOTAS.md + verificación final.

## Log

- L1 (2026-11-09): Usuario creó `errores/` con 17 capturas de overlay sin zona/barrio y una
  de "Seguir aceptando". Pidió revisar una por una, arreglar los fallos y evaluar el clic
  automático. Confirmó implementar todo (2 fixes + AccessibilityService).
- L2 (2026-11-09): Análisis de las 17 capturas. Hallazgos:
  - Bug real 1: comuna partida en otra línea (capturas 7, 13, 16) → fix con `AddressLines.joinComuna`.
  - Bug real 2: overlay con "—" transitorio antes de que el OCR lea direcciones (capturas 4, 6, 8, 9).
  - Limitaciones del asset (no bugs): "Petecuy"/"Alfonso López" sin número, negocios sin comuna,
    municipios vecinos (Yumbo/Palmira).
- L3 (2026-11-09): Implementados T1 (AddressLines + findAddressBelow + tests), T2 (no mostrar
  overlay sin direcciones), T3 (AutoAcceptService + manifest + XML + UI Flutter). Tests verdes,
  flutter analyze limpio. App reinstalada en el Samsung (PID 1657). Falta verificación en campo
  del AccessibilityService por parte del usuario (requiere activarlo en Ajustes > Accesibilidad).
- L4 (2026-11-19): Mejoras adicionales:
  - `findAddressBelow` verifica municipios vecinos en líneas cercanas (Salento, Guabinas).
  - `BarrioIndex.resolve` devuelve null si el texto contiene municipio vecino.
  - Auto-aceptar "Seguir aceptando" mejorado: busca en árbol de accesibilidad completo.
  - `AddressLines.joinComuna` acepta cualquier línea con comuna (no solo "Comuna N" pura).
  - `MAX_COMUNA_GAP` aumentado de 90 a 150px.
  - Reintento 3 veces antes de "Sin dirección".
  - Overlay muestra "Fuera de Cali" para municipios vecinos.
  - Debug agregado para el destino (similar al pickup).
  - App reinstalada (PID 32740). Pendiente verificación en campo.


- L5 (2026-11-23): Revision de las 6 capturas de errores/:
  - error precio.jpg: COP/km mostraba 3317 (verde) porque el OCR leyo "11,5 km" como
    "1,5 km". Fix: RateCalculator.repairDistance repone un digito cuando la velocidad
    implicita es absurda, aplicado por tramo en extractTrip.
  - Capturas 205242/205310/212225/212327: "Sin dirección" porque la comuna quedaba
    partida ("... Comuna" + "19"/"17" en la linea siguiente). Fix: AddressLines.comunaText
    + indAddressBelow reescrito. Ahora muestra 2 barrios de la comuna + zona.
  - seguir aceptando solicitudes.jpg: el auto-click no disparaba. Fix: AutoAcceptService
    reescrito (BFS por texto/descripcion, click en ancestro clickeable, gesto de respaldo)
    y config del servicio con canPerformGestures + lagRetrieveInteractiveWindows.
  - Tests: 38/38 verdes (nuevos de comuna partida y repairDistance). lutter analyze limpio.
  - Pendiente: reinstalar y reactivar el servicio en Ajustes > Accesibilidad.
- L6 (2026-12-05):
  - Detección exacta `"seguir aceptando solicitudes"` en `OverlayService` y `AutoAcceptService` (evita falsos positivos).
  - Se quitó el `Toast` de feedback del click en `AutoAcceptService`.
  - Zona de click manual configurable; se usa por defecto cuando hay un punto guardado.
  - Auto-click limitado a la sesión de overlay (`overlayActive`) y detenido en `OverlayService.onTaskRemoved` al cerrar la app.
  - Nuevo interruptor **Guardar registros** (`getOfferLogEnabled`/`setOfferLogEnabled`).
  - `widget_test.dart` actualizado; `flutter test` pasa y `flutter analyze` limpio.
