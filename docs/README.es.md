# Galaxy Camera Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Galaxy Camera Tools es un módulo experimental de Vector que amplía las funciones de Samsung Camera, Samsung Capture, Camera Assistant y Expert RAW. Cada función se puede activar o desactivar por separado y la configuración se mantiene sincronizada entre la aplicación y Camera Assistant.

Los APK de lanzamiento firmados más recientes están disponibles en [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) o en [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases).

## Requisitos

Se requiere un dispositivo Galaxy ARM de 64 bits (`arm64-v8a`), Android 15 (API 35) o superior, un entorno root compatible y Vector con soporte para libxposed API 102. La aplicación apunta a Android 17 (API 37).

- **Android 15 / One UI 7 y Android 16 / One UI 8**: admiten optimización de inicio, el control nativo de sonido del obturador en compilaciones compatibles de Samsung Camera y la supresión de sonidos forzados cuando Samsung Capture graba o captura la pantalla de la cámara.
- **Android 17 / One UI 9**: añade mejoras de foto y vídeo, Expert RAW, Camera Assistant, linterna desde el Panel rápido y lentes Camera2 adicionales en aplicaciones de terceros.

## Funciones

| Función | Comportamiento |
| --- | --- |
| Optimización de inicio de Samsung Camera | Omite registros innecesarios de BroadcastReceiver al iniciar |
| Sonido del obturador | Muestra el interruptor nativo de sonido del obturador en los ajustes de Samsung Camera y elimina la reproducción forzada en compilaciones compatibles. En Android 15–17 también suprime sonidos forzados de Samsung Capture (`com.samsung.android.app.smartcapture`) |
| Vista previa de foto a 60 fps | Mantiene la solicitud de 60 fps al hacer zoom en vistas previas compatibles, incluso con avisos térmicos leves, y regresa a la tasa original con altas temperaturas |
| Vista previa de foto más ligera | Reduce la resolución de la vista previa en fotos traseras compatibles sin alterar la resolución de la foto guardada |
| Mostrar lente activa | Indica en la parte superior de la vista previa la lente física en uso con un estilo integrado a la interfaz original, adaptado a vertical y horizontal |
| Cambio suave de lentes | Zoom logarítmico continuo en tiempo real en Foto y Vídeo, incluyendo Superestable y bloqueo de horizonte |
| Nunca usar teleobjetivo 3× | Requiere el módulo HAL complementario para KernelSU, APatch o Magisk (instalación y actualización automática desde la app). En 3× usa recorte del gran angular; el 5× sigue disponible. Desactivado, el HAL es 100% original |
| Modo Macro | Añade un modo Macro nativo a Samsung Camera (requiere HAL complementario v0.2.45 o posterior), fijo en el ultra gran angular 0.6× con enfoque láser y zoom hasta 15× con accesos directos 0.6 / 1 / 2 / 3 / 5 / 10 / 15× |
| 120 fps en vídeo normal | Añade opciones traseras compatibles FHD y UHD 120 fps al modo Vídeo normal |
| Luz en ultra gran angular | Permite usar el flash y la luz de vídeo originales con el ultra gran angular trasero |
| Bloqueo de enfoque con flash | Mantiene el enfoque previo al disparo y restaura el AF tras capturar o cancelar |
| Linterna en el Panel rápido | Permite controlar la linterna mientras se usa la cámara trasera en foto o vídeo normal |
| Cambio de lentes en Expert RAW | Transición suave con zoom y fundido hacia la nueva lente |
| Camera2 en apps de terceros | Permite seleccionar lentes traseras adicionales en apps de cámara compatibles |

## Instalación y uso

1. Instala el APK firmado desde [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) o [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases).
2. Activa Galaxy Camera Tools en Vector y selecciona los objetivos de la tabla inferior según las funciones que quieras usar.
3. Tras instalar o actualizar el APK, fuerza el cierre y vuelve a abrir las aplicaciones afectadas. Si incluiste SystemUI, recárgalo también (puedes usar [Galaxy Reload](https://github.com/OneUI-Mods/galaxy-reload)).
4. Activa las funciones deseadas en Galaxy Camera Tools o Camera Assistant. En una instalación limpia, todos los interruptores de cámara están desactivados.

| Funciones | Alcance en Vector |
| --- | --- |
| Optimización de inicio, obturador, foto, vídeo, lente activa, omitir 3×, Modo Macro, luz ultra gran angular, bloqueo de enfoque | Samsung Camera |
| Supresión de sonidos forzados en grabaciones y capturas de pantalla de la cámara | Samsung Capture (`com.samsung.android.app.smartcapture`) |
| Ajustes adicionales en Camera Assistant | Camera Assistant |
| Transiciones de lentes RAW | Expert RAW |
| Linterna en el Panel rápido | Samsung Camera y SystemUI |
| Lentes adicionales en apps de terceros | Añade cada app de cámara que quieras usar |

### Usar la omisión de teleobjetivo 3× y el modo Macro

Los ajustes aparecen si Camera2 detecta un gran angular y un teleobjetivo de unos 3× en la misma cámara trasera. Macro también requiere un ultra gran angular. Al instalar y arrancar se verifican ambas bibliotecas CamX (SAT y MCX). Los parches actuales requieren cuatro cámaras con dos teleobjetivos. Los HAL no compatibles conservan el funcionamiento original.

1. En la parte superior de la pestaña **Cámara**, pulsa instalar (o actualizar) en la tarjeta del **módulo HAL complementario** y concede acceso root. También puedes instalar el ZIP independiente mediante KernelSU, APatch o Magisk.
2. Realiza un **reinicio normal del dispositivo** tras la primera instalación y tras cada actualización del módulo complementario. Una vez activo, también admite reinicios suaves.
3. Cuando la tarjeta indique activo, activa **Nunca usar teleobjetivo 3×** o **Modo Macro** y vuelve a abrir Samsung Camera.

Al abrir Galaxy Camera Tools, actualiza automáticamente el módulo complementario si la versión incluida es más reciente. El Modo Macro requiere el módulo complementario v0.2.45 o superior seguido de un reinicio normal.

### Interfaz, temas y configuración

En Android 17 dispone de cuatro pestañas (**Cámara**, **Expert RAW**, **Camera2** y **Estado e información**); en Android 15 y 16 solo muestra Cámara y Estado e información. Utiliza Material 3 (claro/oscuro) con soporte para **Material You** (colores dinámicos según el fondo de pantalla).

- **Sonido del obturador**: desbloquea primero el ajuste en la pestaña Cámara y luego actívalo o desactívalo en los ajustes de Samsung Camera.
- **Cambio suave de lentes**: se configura de forma independiente en Cámara y Expert RAW y funciona incluso con la vista previa a 60 fps desactivada.
- **Lentes Camera2 adicionales**: requieren permiso de cámara y un selector de lentes en la app de destino.
- Los procesos dependientes de ajustes o caché se inicializan tras el **primer desbloqueo después del arranque** mediante notificación del sistema, sin sondeos ni servicios residentes adicionales.

## Idiomas compatibles

La aplicación admite por completo los 10 idiomas siguientes. En Android 13 y posteriores, también puedes elegir el idioma de la aplicación de forma independiente desde los ajustes de idioma por aplicación de Android (**Ajustes → Aplicaciones → Galaxy Camera Tools → Idioma**).

- Inglés (`en`)
- Japonés (`ja`)
- Coreano (`ko`)
- Chino simplificado (`zh-CN`)
- Chino tradicional (`zh-TW`)
- Ruso (`ru`)
- Portugués (Brasil) (`pt-BR`)
- Indonesio (`id`)
- Turco (`tr`)
- Español (`es`)

## Compatibilidad tras actualizaciones

Después de actualizar una aplicación objetivo, abre primero Galaxy Camera Tools hasta que termine la preparación y luego reabre la aplicación objetivo. El módulo utiliza DexKit 2.3.1 para localizar clases, métodos y campos dinámicamente sin listas fijas de compilaciones y almacena los resultados en caché por generación. Si no es posible identificar un objetivo de forma unívoca, esa función queda inactiva de forma segura.

## Limitaciones y comprobaciones previas

- 120 fps cubre solo configuraciones traseras FHD/UHD 16:9 compatibles (no 8K, HD, cámara frontal ni relaciones de aspecto inusuales).
- La vista previa a 60 fps depende del tamaño de imagen, luz, temperatura y procesamiento; las protecciones térmicas de Samsung siguen activas.
- **Vista previa de foto más ligera** reduce solo la vista previa y conserva intacta la resolución de las fotos guardadas.
- La linterna del Panel rápido se apaga automáticamente al salir de la cámara, manteniendo las protecciones térmicas y de batería.
- Antes de una grabación importante, realiza una prueba breve para comprobar vídeo, audio y las funciones necesarias.

## Desactivación y recuperación

Para desactivar una función, apaga su interruptor y vuelve a abrir la app objetivo; para detener todo el módulo, desactívalo en Vector y recarga los procesos objetivo.

La protección contra fallos (**CrashGuard**) suspende los cambios en una aplicación tras tres cierres inesperados confirmados en dos minutos después de operar el módulo (ignora reinicios normales y ANR en segundo plano). Se restablece automáticamente al cambiar la versión del módulo o de la app, o manualmente desde **Estado e información**.

## Desarrollo y licencias

El APK de lanzamiento incluye solo `arm64-v8a` y los 10 idiomas indicados, emplea R8 para reducir código y recursos, elimina metadatos innecesarios y cuenta con firma V2/V3. El módulo se desacopla inmediatamente de procesos auxiliares fuera de su alcance.

Consulta la [guía de desarrollo](development.md) y el [entorno de compilación](build-environment.md). Informa de errores en [Issues](https://github.com/OneUI-Mods/GalaxyCameraTools/issues) indicando modelo del dispositivo, versiones del sistema y app objetivo, y pasos para reproducirlo.

Publicado bajo [MIT License](../LICENSE). En **Estado e información → Licencias de código abierto** puedes buscar y copiar los textos de licencia a pantalla completa. No incluye binarios, imágenes ni código de Samsung.

[Catálogo de aplicaciones OneUI Mods](https://github.com/OneUI-Mods)

## Apoya el desarrollo

Si este proyecto te resulta útil, puedes apoyar mi trabajo a través de [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoya el desarrollo](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
