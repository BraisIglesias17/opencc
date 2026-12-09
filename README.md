# OpenCC

Ciclocomputador de código abierto para Android. Convierte un móvil pequeño (idealmente
rugerizado, de ~4") en un ciclocomputador al estilo de los de gama alta: datos grandes y
configurables, grabación fiable con la pantalla apagada, sensores Bluetooth, navegación por
rutas GPX y exportación a GPX/TCX.

## Funciones

- **Pantalla de datos**: páginas deslizables con un dato grande y cinco más. Mantén pulsado
  un dato para cambiarlo (33 campos: velocidad, medias, distancia, tiempos, altitud,
  desnivel, pendiente, pulso, cadencia, potencia 3 s/media/normalizada, vueltas, ruta…).
- **Grabación**: servicio en primer plano con GPS a 1 Hz, autopausa, vueltas manuales y
  automáticas, y recuperación automática si la app se cierra a mitad de salida.
- **Altitud precisa**: usa el barómetro si existe (calibrado con el GPS) y altitud sobre
  el nivel del mar (MSL) en Android 14+.
- **Sensores BLE estándar**: pulso (0x180D), velocidad/cadencia (0x1816) y potencia
  (0x1818), con reconexión automática.
- **Rutas GPX**: importa desde el selector de ficheros o abriendo un `.gpx` desde otra app.
  Muestra la ruta en el mapa, el perfil de elevación con tu posición, la distancia y el
  desnivel restantes, el tiempo estimado y un aviso (vibración + pitido) si te sales.
- **Salida libre**: sin ruta, graba como cualquier ciclocomputador (botón «Salida libre» para
  quitar la ruta activa antes de empezar).
- **Mapas offline** (Mapsforge, vectoriales, renderizados en el móvil): al importar una ruta
  se descarga solo la región más pequeña que la cubre (p. ej. Galicia, 87 MB), por WiFi y con
  el gestor de descargas del sistema. En el primer arranque se precargan Galicia (Ourense) y
  Madrid. También se pueden buscar regiones o importar ficheros `.map`.
- **Mapa** con la ruta, el track grabado y la posición; usa OpenStreetMap online si no hay
  mapa offline.
- **Optimizado para móviles modestos**: caché de teselas acotada a 100 MB, pocos hilos de
  render, rutas y tracks simplificados para dibujar, búsqueda de ruta con ventana local.
- **Historial** con mapa, perfil, estadísticas y vueltas de cada actividad.
- **Exportación** a GPX (con pulso, cadencia y potencia) y TCX (con vueltas), compartible
  con Strava, Garmin Connect, Drive, email…
- **Tema** oscuro o claro de alto contraste (el claro se lee mejor al sol en LCD).

Sin Google Play Services: funciona en cualquier Android 8.0 (API 26) o superior.

## Hardware recomendado

Cualquier Android 8+ con GPS sirve. Para usarlo en la bici conviene:

- Pantalla de 4–4,5" y buena legibilidad al sol.
- Resistencia IP68 (p. ej. Unihertz Atom XL, Phonemax R4GT, Unihertz Tank Mini).
- **Barómetro**, para un desnivel fiable.
- Batería de 4000 mAh o más.
- Una capa de Android que no cierre apps en segundo plano. En Xiaomi/Huawei/Oppo hay que
  quitar las restricciones de batería a OpenCC.

## Compilar

Requiere JDK 17+ y el Android SDK (platform 35).

```bash
./gradlew assembleDebug          # APK en app/build/outputs/apk/debug/
./gradlew testDebugUnitTest      # tests del núcleo
./gradlew installDebug           # instala en un móvil conectado por USB
```

## Estructura

```
app/src/main/java/com/opencc/
├── core/        Lógica pura y testeada: métricas, desnivel, rutas, GPX/TCX, BLE, mapas
├── data/        Estado de la salida, almacenamiento, ajustes y exportación
├── recording/   Servicio en primer plano (GPS, barómetro, sensores, avisos)
├── sensors/     Conexión Bluetooth LE
└── ui/          Interfaz Jetpack Compose
```

El catálogo de regiones (`app/src/main/assets/map_catalog.json`) se regenera con
`python3 tools/generate_map_catalog.py`.

Las actividades se guardan en el almacenamiento privado de la app (`activities/*.csv` +
`*.json`) y las rutas en `routes/*.gpx`.

## Próximos pasos

- Exportación FIT y subida directa a Strava.
- Indicaciones de giro (turn-by-turn) y aviso de próxima subida.
- Zonas de pulso/potencia y alertas configurables.
- Sensores ANT+ (requiere hardware compatible).

## Licencia

[GPL-3.0](LICENSE). Mapas © colaboradores de OpenStreetMap.
