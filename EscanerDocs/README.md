# Escáner Docs

App de Android para escanear documentos, **100 % sin internet**. Todo (detección de bordes,
recorte, filtros, PDF y lectura de texto) ocurre dentro del teléfono.

## Funciones

**Escanear**
- Cámara en modo lote: tomas varias fotos seguidas y luego las recortas todas.
- Flash: apagado, automático, encendido y linterna.
- Importar varias fotos a la vez desde la galería del teléfono.
- Recorte automático: después de tomar o importar la foto, la app encuentra los bordes de
  la hoja y la recorta sola, sin tocar las esquinas. Funciona también con la hoja sobre
  otras hojas impresas: primero "borra" la tinta (texto, notas, pentagramas) y luego busca
  las 4 líneas rectas del borde con el contorno más continuo.
- Flujo en 3 pasos: 1) tomar las fotos, 2) revisar el resultado (filtro, intensidad,
  cortar manualmente), 3) elegir formato y compartir.
- Botón «Cortar manualmente» (4 esquinas que se arrastran, con lupa) por si el recorte
  automático no queda bien. En Ajustes se puede activar revisar el recorte de cada página
  al escanear.
- Corrección de perspectiva: el documento queda derecho aunque la foto esté inclinada.

**Editar**
- Filtros por página: Original, Mejorado (quita sombras y aclara el fondo), Grises,
  Blanco y negro, Aclarar. Barra de intensidad (0–100 %) por página: en Blanco y negro,
  bajarla suaviza el texto mezclándolo con una versión en grises.
  Botón para aplicar el filtro y la intensidad a todas las páginas.
- Rotar, volver a recortar, reordenar y borrar páginas.
- Agregar páginas a un documento existente (cámara o galería).
- Texto (OCR): extrae el texto de la página para copiarlo o compartirlo.

**Guardar y compartir** (se abre solo al terminar un escaneo)
- Formatos: PDF, JPG o PNG.
- PDF: tamaño A4, Carta, Oficio o ajustado a la imagen; márgenes opcionales.
- Calidad alta, media o baja (archivo liviano).
- Guardar imágenes directo en el carrete de la cámara (DCIM/Camera) o en un álbum
  propio "EscanerDocs".
- Los PDF se guardan en Descargas/EscanerDocs (la galería no muestra PDF); opción de
  guardar además las páginas como fotos en la galería.
- "Guardar en…" para elegir cualquier carpeta.
- Botones directos para Gmail, Drive, Outlook, WhatsApp (o WhatsApp Business) e Instagram,
  con el ícono real de cada app instalada, y "Más apps" para el resto.
  Instagram no acepta PDF: en ese caso la app envía las páginas como JPG.

**Organizar**
- Lista de documentos con miniatura, búsqueda por nombre, renombrar, duplicar y eliminar.
- Ajustes: filtro inicial, detección automática y revisar el recorte al escanear.
- Tema claro y oscuro automático.

**Privacidad**: el permiso de internet se elimina del manifiesto, así que la app no puede
enviar nada fuera del teléfono. Los escaneos se guardan en el almacenamiento privado de la app
hasta que tú los guardas o compartes.

## Cómo abrirlo y compilarlo

1. Descomprime el .zip en tu repositorio (la carpeta raíz es la que contiene `settings.gradle.kts`).
2. Abre **Android Studio** → *Open* → selecciona esa carpeta.
3. Espera la sincronización de Gradle. **La primera vez el computador sí necesita internet**
   para descargar las librerías (Android, OpenCV, ML Kit, CameraX). La app ya instalada no.
4. Conecta tu teléfono con la *Depuración USB* activada (Ajustes → Acerca del teléfono →
   toca 7 veces "Número de compilación" → Opciones de desarrollador → Depuración USB)
   y presiona ▶ *Run*.

Para generar un APK e instalarlo sin cable: *Build → Build App Bundle(s) / APK(s) → Build APK(s)*.
Los APK quedan en `app/build/outputs/apk/`. Usa el que dice `arm64-v8a` (casi todos los
teléfonos actuales) o el `universal` si no estás seguro. Para la versión optimizada usa
*Build → Generate Signed App Bundle or APK* o la tarea `assembleRelease`
(viene configurada con la firma de depuración para que se pueda instalar directamente).

Requisitos: Android Studio Ladybug (2024.2) o más reciente. El teléfono necesita Android 7.0 o superior.

## Estructura

```
app/src/main/java/com/escanerdocs/app/
├── EscanerApp.kt              Inicia OpenCV y el repositorio
├── MainActivity.kt
├── data/
│   ├── Models.kt              Documento, página, filtros, formatos
│   ├── DocumentRepository.kt  Guarda documentos (JSON + imágenes) en el teléfono
│   ├── ScanSession.kt         Fotos del escaneo en curso
│   └── Prefs.kt               Preferencias recordadas
├── processing/
│   ├── DocumentProcessor.kt   Detección de bordes, perspectiva y filtros (OpenCV)
│   ├── ImageUtils.kt          Lectura, rotación EXIF y guardado de imágenes
│   └── OcrHelper.kt           Lectura de texto (ML Kit, modelo incluido)
├── util/
│   ├── Exporter.kt            Genera PDF/JPG/PNG, guarda en galería y comparte
│   └── PdfWriter.kt           Escritor de PDF propio (PDF livianos con JPEG)
└── ui/
    ├── AppNav.kt              Navegación entre pantallas
    ├── components/            Vista de recorte, diálogos, importador de galería
    ├── screens/               Inicio, Cámara, Recorte, Documento, Guardar/Compartir
    └── theme/
```

## Librerías externas

Se descargan solas con Gradle (no hay que copiar código de otros repositorios):

| Librería | Para qué | Licencia |
|---|---|---|
| OpenCV 4.10 (`org.opencv:opencv`) | Bordes, perspectiva, filtros | Apache 2.0 |
| ML Kit Text Recognition (versión *bundled*) | OCR sin internet | Términos de Google ML Kit |
| CameraX | Cámara | Apache 2.0 |
| Jetpack Compose / Material 3 | Interfaz | Apache 2.0 |

## Si algo falla al compilar

- **Versiones**: si Android Studio sugiere actualizar el plugin de Android (AGP) o Kotlin,
  acepta; las versiones están en `gradle/libs.versions.toml`.
- **"Duplicate class" o "2 files found with path lib/…/libc++_shared.so"**: ya está
  contemplado en `app/build.gradle.kts` (`pickFirsts`).
- Si el OCR diera problemas por el permiso de internet eliminado, borra la línea
  `INTERNET ... tools:node="remove"` en `AndroidManifest.xml`.
