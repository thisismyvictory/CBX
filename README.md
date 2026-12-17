# CBX

**CBX — Lector de cómics ligero para Android (CBR, CBZ, RAR y ZIP).**

Aplicación Android nativa construida con Kotlin, Jetpack Compose y Material 3, diseñada para leer cómics locales de forma fluida, minimalista y sin anuncios.

---

## Características principales

- **Lectura flexible:** Modo horizontal página por página (`HorizontalPager`) y modo vertical continuo tipo Webtoon (`LazyColumn`).
- **Zoom con gestos:** Pinch-to-zoom, doble toque para acercar o alejar y desplazamiento suave cuando la página está ampliada.
- **Controles minimalistas (HUD):** Toca el centro de la pantalla para mostrar u ocultar la barra superior (título y cambio de modo de lectura) y la barra inferior con `Slider` de salto rápido e indicador `Página X / Total`.
- **Biblioteca con Storage Access Framework:** Selecciona tu carpeta local de cómics con permisos persistentes (`ACTION_OPEN_DOCUMENT_TREE`), portada automática y barra de progreso sutil por título.
- **Historial de lectura:** Registro ordenado del cómic más reciente al más antiguo con miniatura, ruta legible en el dispositivo, barra de progreso, fecha/hora y acceso directo a la última página leída.
- **Cambio de tema:** Selector entre **Modo Oscuro** (por defecto), **Modo Claro** y **Seguir al sistema**, con soporte para colores dinámicos (**Material You** en Android 12+).
- **Soporte inteligente de `.ZIP` y `.RAR`:**
  - Si el archivo contiene imágenes directamente, se abre como un cómic normal.
  - Si contiene múltiples cómics internos (`.cbz`, `.cbr`, `.pdf`) o subcarpetas de capítulos, ofrece descomprimir en temporal (`cacheDir`) para leer al instante o extraer en una subcarpeta dentro de la Biblioteca.
- **Optimización de memoria y caché:** Carga de páginas bajo demanda con **Coil**, downsampling automático, caché en disco y decodificación `RGB_565` para prevenir `OutOfMemoryError`.

---

## Stack tecnológico

- **Lenguaje:** Kotlin
- **UI:** Jetpack Compose + Material 3 (Material You)
- **Arquitectura:** MVVM limpia con `ViewModel` y `StateFlow`
- **Persistencia:** Room (biblioteca, progreso e historial) + DataStore Preferences (carpeta, tema y modo de lectura)
- **Imágenes y caché:** Coil (`coil-compose`) con `Fetcher` y `Keyer` personalizados
- **Lectura de archivos:**
  - `ZipInputStream` nativo de Java/Android (CBZ / ZIP)
  - `junrar` (CBR / RAR)
  - Storage Access Framework (`DocumentFile` / `ACTION_OPEN_DOCUMENT_TREE`)

---

## Requisitos mínimos

- **Android 8.0 Oreo** (`minSdk 26`) o superior
- **Target SDK:** `35`
- **JDK:** 17+

---

## Cómo compilar

### Desde Android Studio
1. Clona el repositorio:
   ```bash
   git clone https://github.com/thisismyvictory/CBX.git
   ```
2. Abre la carpeta `CBX` en **Android Studio** (Ladybug o superior recomendado).
3. Espera a que Gradle sincronice las dependencias (Android Studio generará automáticamente `local.properties` con la ruta de tu SDK).
4. Ejecuta la configuración `app` en un emulador o dispositivo físico.

### Desde línea de comandos (Gradle)
Asegúrate de tener `ANDROID_HOME` configurado o un archivo `local.properties` con `sdk.dir=/ruta/a/tu/Android/Sdk`:

```bash
./gradlew assembleDebug
```
