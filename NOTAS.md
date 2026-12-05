# BestOption (BO2) — Dev log y estado

Overlay en Android/Flutter que lee ofertas en pantalla (OCR con ML Kit), muestra distancia/proximidad/precio
y compara tarifas en COP/km. Éste archivo es vivo: cada vez que se arregle o añada algo, se registra aquí.

## Arquitectura

```
lib/main.dart                 Flutter (ajustes, umbrales, revisar oferta log)
MainActivity.kt               Canal MethodChannel 'com.example.bo2/overlay' (permisos, config, logs)
OverlayService.kt             Captura de pantalla + OCR + overlay flotante + log offline
AddressParser.kt              Normaliza y extrae vía/cruce/placa de direcciones de Cali
BarrioIndex.kt                Índice offline de barrios (asset cali_barrios_index.txt)
OfferLogger / OfferLogFormatter
                              Registro offline de ofertas (JSONL) para revisar cuando la app
                              se usa sin el PC conectado
assets/cali_barrios_index.txt  337 barrios de Cali + 24 000 esquinas + 8000 placas
assets/cali_zonas_index.txt   Mapa pragmatógico barrio → zona (ver "Zonas" más abajo)
```

## Comandos dev útiles

```
flutter analyze                                    # lint
cd android && ./gradlew.bat :app:testDebugUnitTest # suite de tests Kotlin (sin Android)
flutter run -d R5CTC23SPTK                         # correr en el Samsung conectado
adb shell run-as com.example.bo2 cat files/offers_log.jsonl   # sacar el log de ofertas
```

El log offline registra **cada oferta que se muestra**: ts, precio, km/trip/min, primera km,
proximidad, tasa COP/km, verdicto, paradas, direcciones crudas, barrio y comuna resueltos.
Cuando el overlay no resuelve un barrio, queda `null` en el log — así podemos ver qué falta
en el índice.

## Ofertas: OCR y filtros

Normalización en `AddressParser`:
- Normaliza Unicode (NFD, sin diacríticos) y uppercase.
- ABBR: `CLL|CLLE|CL|CI|C1`→CALLE, `CRA|CR|CARR|KRA|KR`→CARRERA, `AV|AVDA`→AVENIDA,
  `DG|DIAG`→DIAGONAL, `TV|TR|TRANS|TRAVESSA|TRAVESA|TRAVESIA`→TRANSVERSAL, `NTE|NORT`→NORTE, `N`→NORTE, `S`→SUR,
  etc.
- Saltos tolerados para errores de OCR: `Carrera la 3`, `Vereda del Palmar, Carrera 34 …`, `#8 Norte-75`, `Comnuna G`,
  `Travessa 25c`.
- Artículos intermedios (`LA`, `EL`, `LOS`, `LAS`, `DE`, `DEL`, `UN`, `UNO`) se saltan.
- `viaWithoutTrailingDirection` y `viaWithoutLetterSuffix` reintentan con o sin sufijo de
  calles cuando el índice no tiene la vía exacta.

Índice:
- `looksLikeAddress()` para descartar negocios truncados.
- `resolve()`: `O` (excepciones por placa) → `P` (mayoritario por esquina) → nearest cross (±12) →
  `V` (vía-sólo y si la comuna concuerda; sin comuna sólo si toda la vía es de un barrio) → null.
- **NO resuelve** negocios ("Mantra Rooftop") → devuelve null, el overlay los pinta en blanco.
- Entrada genérica `Urbanización` en el asset se filtra (no es información útil).

Para `OfferLogger`: solo escribe cuando `shownPrice != amountStr` y la oferta es válida;
la app no duplica mientras la popup esté en pantalla (los re-ofertados están bien, son de uso real).

## Detección de errores en vivo

Mensajes clave del overlay en logcat `BO2Price`:
- `lines=... offer=true/false`
- `RESULT ...`        (oferta grabada)
- `ADDR ...`          (qué barrio/comuna resolvió cada extremo)
- `oferta descartada ...`  (falló el filtro, no se muestra)
- `tripLine ...`      (distancias OCR lineales)

Los mensajes `TransportRuntime… FIREBASE_ML_SDK` son telemetría interna de ML Kit, no errores.

## Zonas de viaje

Objetivo del dueño: "que me diga el destino es al oriente / al sur / etc.", sin GPS (la app solo
captura la pantalla) y sin permisos nuevos.

No usamos los límites oficiales IDESC (`zonas_geograficas.pdf`, 6 zonas por calles) porque
**no están expuestos como servicio ni como capa descargable**; construir polígonos del PDF
tuvo residuales enormes y no converge de forma confiable.

Mapeo pragmático **comuna → zona** que se acuerda con el dueño del proyecto.

| Zona | Comunas |
|---|---|
| Occidente | 01, 18 |
| Norte | 02, 04, 05, 06 |
| Centro histórico | 03, 09 |
| Centro geográfico | 08, 10, 11, 12, 19 |
| Oriente | 07, 13, 14, 15, 16, 21 |
| Sur | 17, 20, 22 |

Para cada barrio el índice `cali_zonas_index.txt` trae `Z|barrio|zona` y además `C|comuna|zona`
para cuando el overlay no tiene barrio resuelto (negocios, direcciones sin vértice). La app
muestra `barrio · Zona` y colorea la zona/título de la tarjeta según la comuna:
- **Rojo** (reduce calidad de tarifa): 06, 01, 07, 13, 14, 15, 16, 20, 21, 22
- **Naranja**: 18, 02
- **Verde**: resto

El mapeo no es oficial IDESC; es una decisión de producto.

## Estado del log offline (04/11/2026)

`files/offers_log.jsonl` lleva 237 registros desde el 2026-11-03 18:19 hasta 2026-11-04 21:59, en orden cronológico ascendente por diseño (append-only).

- 127 MALO · 60 BUENO · 50 REGULAR
- 179 Cerca · 58 Lejos
- 161/237 con barrio de recogida resuelto; 141/237 con barrio de destino.
- 19/237 con `displayedRate` (tarifa visible de la app); 0 pares fuera de orden temporal.
- Muchos duplicados consecutivos son reapariciones legítimas de la misma oferta (confirmado con el dueño).
- `flutter analyze` OK; `:app:testDebugUnitTest` verdoso.

No requiere reordenamiento ni dedup por ahora.

5. **Fix overlay + auto-aceptar** (2026-11-09, sin commitear aún):
   - `AddressLines.joinComuna`: une la comuna cuando el OCR la deja sola en la línea siguiente
     ("Parada de Autobús Cl 62A entre Kr 1B4 y 1B5," / "Comuna 5").
   - El overlay ya no se muestra con "—" antes de que el OCR tenga al menos una dirección.
   - `AutoAcceptService`: AccessibilityService que detecta "Seguir aceptando solicitudes"
     (DiDi Conductor) y hace click. Requiere activación manual en Ajustes > Accesibilidad;
     botón "Activar acceso automático" en la app.
6. **Fix direcciones + COP/km grande** (2026-11-09, sin commitear aún):
   - `looksLikeAddress` ahora acepta direcciones que `AddressParser.parse` entiende
     (toleran artículos OCR: "Cra. la 12", "Cra. l 70").
   - Cuando no hay barrio ni texto para una dirección, el overlay muestra "Sin dirección"
     en gris en vez del guion "—".
   - El número de COP/km pasa de 15f a 24f para leer de lejos.
   - Diagnóstico desde los logs: el "—" persistente venía de frames donde el OCR aún no
     capturó el destino, o de destinos que son negocios/municipios sin comuna ni barrio.
   - `AddressLines.joinComuna` ahora acepta cualquier línea que contenga comuna (no solo
     "Comuna N" pura), para capturar la comuna cuando el OCR la parte en otra línea.
   - `MAX_COMUNA_GAP` aumentado de 90 a 150px para capturar comunas más lejanas.
   - Direcciones en municipios vecinos (Yumbo, Palmira, Jamundí, Candelaria, Florida)
     ya no se asignan zona de Cali: `BarrioIndex.resolve` devuelve null si el texto contiene
     un municipio vecino, y el overlay muestra "Fuera de Cali" en gris.
   - `findAddressBelow` ahora verifica si alguna línea cercana menciona un municipio vecino
     (Salento, Guabinas, etc.) y si sí, no resuelve (evita asignar zona de Cali a Yumbo).
   - Reintento 3 veces antes de mostrar "Sin dirección": muestra "—" durante 3 frames,
     solo después "Sin dirección".
   - Auto-aceptar "Seguir aceptando" mejorado: busca en el árbol de accesibilidad completo
     (no solo en ev.text) para detectar el botón naranja.
   - Agregado debug para el destino (similar al pickup) para diagnosticar por qué no se
     captura la comuna en líneas separadas.
   - Reintento 3 veces antes de mostrar "Sin dirección": si no se lee dirección, se muestran
     "—" durante 3 frames; solo después se muestra "Sin dirección".
7. **Sugerencia de barrios por comuna** (2026-11-09, sin commitear aún):
   - Nuevo asset `cali_comunas_index.txt` (generado por `tools/build_cali_comunas_index.mjs`
     con los 2 barrios más grandes por comuna usando shape_area del WFS IDESC).
   - `BarrioIndex.barriosOfComuna(c)` devuelve esos barrios.
   - Cuando el overlay no resuelve un barrio (negocio/conjunto sin comuna), muestra
     `barrio1 · barrio2 · zona` en vez de "Sin dirección".
8. **Fix comuna partida / precio / auto-aceptar** (2026-11-23, sin commitear aún):
   - `AddressLines.comunaText(line, nextLine)`: lee "Comuna N" tolerando que el número
     quede solo en la línea siguiente (salto de línea del OCR). Antes "… , Comuna" + "19"
     daba "Sin dirección"; ahora resuelve C19 y muestra 2 barrios + zona.
   - `OverlayService.findAddressBelow` reescrito: usa `looksLikeAddress` para la dirección,
     y si no hay barrio busca una comuna (posiblemente partida en dos líneas) para mostrar
     zona + barrios sugeridos. Nuevo `findComunaText`.
   - `RateCalculator.repairDistance(km, minutes)`: corrige distancias donde el OCR perdió un
     dígito cuando la velocidad implícita es absurda (ej. "11,5 km" leído "1,5 km" en 24 min
     → COP/km 3317; ahora se repara a 11,5 km y el COP/km queda correcto). Se aplica en
     `extractTrip` a cada tramo.
   - `AutoAcceptService` reescrito: escucha estado/contenido/click, espera 200 ms para que
     asiente la UI, recorre ventana activa + ventanas interactivas, busca por texto o
     `contentDescription` ("seguir aceptando", "recibir solicitudes", "seguir recibiendo"),
     hace click en el ancestro clickeable y, si no hay, toca el centro con gesto.
   - `accessibility_service_config.xml`: `canPerformGestures=true`,
     `flagRetrieveInteractiveWindows|flagReportViewIds`, eventos de click.
   - Tests nuevos: `AddressLinesTest` (comuna partida) y `RateCalculatorTest.repairDistance`.


0. Limpieza de material IDESC (2026-11-04) — el PDF del mapa, sus renders/crops, las clasificaciones
   automáticas por barrio/comuna y el mini-proyecto `tools/zonas` (node_modules, barrios.json, comunas.json)
   se eliminaron porque ya no se usan. En `tools/` solo quedan los generadores `build_cali_via_index.mjs`
   y `build_cali_zonas_index.mjs` (vivos) y `Comunas_de_Cali.svg`.

1. **v1.3** — Overlay básico, cali barrio index, clasificaciones COP/km.
2. **Mejora OCR barrios** (2026-11-03/04):
   - Tolerancia a typos del OCR (`Comnuna G → 06`), `TRAVESSA`→TRANSVERSAL, skip artículos,
     prefijos no-vía, vía sin dirección final o sin sufijo de letra.
   - Fix barridos `Urbanización` genérico → null.
   - Filtro anti-OCR `RateCalculator.unreasonablePickup` (recogida >=10 km y > 3x el viaje)
     para que no pase una lectura de tramo imposible como la del `336 COP/km` reportado.
   - Tests de regresión con el asset real (`BarrioIndexTest`).
3. **Logs offline** (2026-11-04):
   - `OfferLogger`/`OfferLogFormatter`/`OfferLogEntry` en Kotlin, JSONL en `filesDir/offers_log.jsonl`.
   - `MainActivity` expone `getOfferLog`, `getOfferLogCount`, `clearOfferLog` vía MethodChannel.
   - UI Flutter con prompt de revisión y botón "Ofertas registradas (N)" para copiar o borrar el
     log cuando conectas el celular al PC.
4. **Zona pragmática por comuna** (2026-11-04):
   - Nuevo asset `cali_zonas_index.txt` (`tools/build_cali_zonas_index.mjs`).
   - `BarrioIndex.zonaOf(barrio)` y `BarrioIndex.zonaOfComuna(c)`.
   - Título `Inicio/Destino · C<comuna>` coloreado (rojo/naranja/verde) y valor `barrio · Zona`
     con la zona en el mismo color. Fallback a la zona de la comuna cuando no hay barrio.

## Tests actuales

`cd android && ./gradlew.bat :app:testDebugUnitTest`
- `AddressParserTest`, `BarrioIndexTest` (incluye regresión con el asset real), `DistanceParserTest`,
  `OfferLogFormatterTest`, `OfferLoggerTest`, `RateCalculatorTest`.

`flutter test` pasa (`test/widget_test.dart` actualizado para verificar `'Registros'` y `'Guardar registros'`).

## Cambios recientes (2026-12-05)

- **Auto-aceptar exacto**: `OverlayService.kt` y `AutoAcceptService.kt` ahora solo hacen click cuando aparece exactamente `"seguir aceptando solicitudes"` (evita falsos positivos con palabras similares).
- **Sin Toast de click**: se eliminó el `Toast` en pantalla (`"Click auto en (x,y)"`) en `AutoAcceptService.kt`.
- **Control de registros**: se agregó el interruptor **Guardar registros** (`getOfferLogEnabled`/`setOfferLogEnabled` en `MainActivity.kt` y verificado en `OverlayService.kt`) y el botón **Borrar registros guardados** en `lib/main.dart`.
- **UI y tests Flutter**: `_SectionCard` usa `Material` y `Expanded` en el título para evitar overflow y asegurar ink splashes de `SwitchListTile`.
- **Zona de click manual**: la app permite fijar el punto donde tocar (`startPickMode` + `getManualTap` en `AutoAcceptService`/`MainActivity`); si hay un punto guardado se usa por defecto.
- **Auto-click solo con sesión activa**: `AutoAcceptService.overlayActive` habilita el click solo mientras el overlay/OCR está activo; `OverlayService.onTaskRemoved` lo apaga y detiene el servicio al cerrar la app desde recientes.

## Pendiente / ideas

- [ ] Que el cuadro flotante no tape contenido pulsable de la app Target (posicionarlo en una esquina)
- [ ] Exportar el log de ofertas vía share-sheet en lugar de solo copiar y borrar
- [ ] Si se pide algo más preciso: construir polígonos de las 6 zonas IDESC y clasificar barrio a barrio
