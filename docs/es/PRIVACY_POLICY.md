# Política de privacidad de GraffitiXR

**Última actualización:** 2026-12-30

**En vigor:** 2026-12-30

HereLiesAZ creó GraffitiXR. Es gratuita y su código está disponible para consulta (source-available). Esta página explica qué hace la app con tu información.

## En resumen

*   Sin cuenta, sin anuncios, sin analítica propia y sin ningún servidor nuestro.
*   No recibimos tus imágenes, proyectos ni ubicación, salvo que nos los envíes tú.
*   Algunas funciones envían datos a Google, GitHub, Hugging Face, otro teléfono o una app que elijas. Todas figuran abajo.

## Lo que se queda en tu teléfono

Tus proyectos y ajustes se guardan en el almacenamiento privado de la app. Añades imágenes con el selector de fotos o archivos de Android, o compartiéndolas con la app; el selector solo le da lo que eliges. Una imagen usada como diseño o fondo se guarda como imagen nueva, sin los datos ocultos (como el GPS) del archivo original. La eliminación del fondo se hace en tu teléfono, con un modelo incluido en la app. Un diseño grande se conserva además a tamaño completo, para mostrar el detalle cuando el teléfono está quieto; también se le quitan los datos ocultos.

## Permisos

*   **Cámara:** para las vistas AR y superposición, capturar tu pared y escanear un código de Link.
*   **Ubicación (opcional):** ver abajo.
*   **Almacenamiento:** solo en Android 9 y anteriores, se pide al guardar una imagen o un timelapse en la galería.
*   **Internet y estado de la red:** para las funciones de abajo que usan una red.

## Ubicación y orientación

La app pide la ubicación cuando empiezas a capturar tu Doodle en AR. Funciona sin ella. Si la permites, el proyecto guarda dónde se hizo la captura (latitud, longitud, altitud y precisión). Android la obtiene mediante los Servicios de Google Play.

El proyecto también guarda cómo se sostenía el teléfono, incluida la dirección de la brújula.

**Compartir proyecto** y Link quitan toda ubicación de la copia que envían. La dirección de la brújula y los ángulos del teléfono permanecen.

## Servicios de Google Play para RA (ARCore)

Esta aplicación funciona con [Servicios de Google Play para RA (ARCore)](https://play.google.com/store/apps/details?id=com.google.ar.core), proporcionados por Google LLC y regidos por la [Política de Privacidad de Google](https://policies.google.com/privacy).

El modo AR usa ARCore en los teléfonos compatibles. ARCore procesa imágenes de la cámara y datos de los sensores de movimiento para seguir tu teléfono. Google indica que además recopila:

*   el identificador de tu cuenta de Google si has iniciado sesión, o un identificador del dispositivo si no;
*   datos de rendimiento y diagnóstico sobre la app, ARCore y tu teléfono;
*   qué funciones de ARCore usa la app.

Google indica que los usa para medir el uso y el rendimiento y mejorar la RA, que no los comparte con terceros y que los cifra en tránsito. Consulta [qué recopila ARCore](https://developers.google.com/ar/develop/play-safety-label) y [cómo trata Google esos datos](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

## Cloud Anchors (solo si lo permites)

Cloud Anchors vuelve a colocar los bordes de tu pared en una visita posterior. La app pregunta la primera vez que marcas los bordes de una pared. Hasta que lo permitas, no se envía nada para esto.

Para hacer posible esta sesión, Google procesará datos de sensores (p. ej., cámara y ubicación). [Más información](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

*   **Qué se envía:** datos visuales de la pared desde la cámara, con la posición del teléfono respecto a ella, al crear el ancla y de nuevo cuando la app la busca.
*   **Cuánto tiempo:** Google indica que los datos visuales subidos para crear un ancla se borran en 24 horas. Google conserva el ancla que construye con ellos. La app pide 1 día.
*   **El ID del ancla** se guarda en el proyecto y va en las copias que compartes.
*   **Desactivarlo:** Ajustes → Privacidad → Cloud Anchors. Detiene el uso posterior. No borra las anclas ya creadas, ni tampoco borrar un proyecto; la app no tiene un botón para eso.
*   **En exteriores:** si además has permitido la ubicación precisa y el teléfono lo admite, la app activa el servicio Geospatial y la geometría de edificios de ARCore. Google procesa tu ubicación precisa y lo que ve la cámara para determinar dónde está la pared en la Tierra, y señala que puede conservar la ubicación de forma anonimizada para mejorar sus servicios. Esa posición se guarda en el proyecto; las copias que compartes o envías por Link no la incluyen. Al desactivar Cloud Anchors también se desactiva esto.

## Link (dos teléfonos)

Link conecta dos teléfonos directamente por la misma Wi-Fi o punto de acceso. Va cifrado y nada pasa por un servidor. El anfitrión muestra un código QR; quien lo escanee puede unirse, así que muéstralo solo a personas de confianza.

*   El anfitrión envía el proyecto (sin ubicación), su Doodle y los cambios, e imágenes de su vista de cámara si el otro teléfono pide verla.
*   El otro teléfono envía sus cambios. También envía imágenes de su cámara para que el anfitrión siga mejor la pared; está activado por defecto. Desactívalo en ese teléfono en Ajustes (**Link: usar también la cámara de este teléfono**).
*   El otro teléfono puede conservar una copia del proyecto.

## Compartir y otras apps

Nada de esto ocurre si no lo haces tú.

*   **Compartir proyecto** crea un archivo con tus imágenes, Doodle, ajustes, dirección de brújula y el ID del ancla si lo hay, sin ubicación. Tú eliges adónde va.
*   Las imágenes exportadas y los vídeos timelapse se guardan en tu galería, donde pueden verlos otras apps que autorices.
*   La herramienta **Plantilla** puede enviar tu diseño a la app independiente Stencil Artist. Stencil Artist y Graffux pueden devolver imágenes o proyectos. Esas apps tienen sus propias condiciones de privacidad.
*   Los enlaces (como la página de versiones o de una tienda) se abren en tu navegador o en la app de la tienda.

## Informes de fallos

La app publicada nunca sube un informe de fallo. Tras un fallo, ofrece **Compartir informe** la siguiente vez que la abres. No se envía nada si no lo usas, y tú eliges adónde va. El informe lleva la fecha, el modelo del teléfono, la versión de Android, la de la app, el error y hasta 1000 líneas del registro de la propia app, que pueden incluir nombres de archivo y detalles del proyecto. La app no escribe tu ubicación en su registro.

Solo las versiones de desarrollo (debug) pueden subir informes, si el desarrollador lo activa e introduce un token de GitHub. Se convierten en issues **públicos** en GitHub.

## Diagnóstico

Si activas **Diagnóstico y capturas automáticas**, la app guarda en tu teléfono capturas de pantalla (que pueden mostrar lo que ve la cámara) y medidas de seguimiento. Allí, **Copy + share report** copia el informe de texto al portapapeles y te deja enviarlo con esos archivos. Incluye el modelo del teléfono y la versión de Android, y ninguna ubicación.

## Actualizaciones y descargas

*   **Búsqueda de actualizaciones:** cada vez que se inicia, la app busca una versión más reciente. No hay ajuste que lo desactive. Una instalación de Google Play pregunta a Google Play; las demás, a GitHub. No se envía nada de tus proyectos. El servidor ve tu dirección IP, como en cualquier solicitud web. No se instala nada si no lo eliges.
*   **Dibujo de líneas:** si activas Líneas (en las versiones que lo tienen), la app pregunta antes de descargar de huggingface.co un modelo de unos 34 MB. La solicitud no lleva nada sobre ti ni tus proyectos; el servidor ve tu dirección IP. El dibujo se hace después en tu teléfono.

## Copias de seguridad y teléfono nuevo

Los datos de la app quedan fuera de la copia de seguridad en la nube de Google. Si cambias de teléfono con la transferencia de dispositivo a dispositivo de Android (Android 12 o posterior), se copian tus proyectos, con sus ubicaciones, y los ajustes.

## Conservación y borrado

Lo que está en tu teléfono permanece hasta que borras el proyecto, borras los datos de la app o la desinstalas. Esto no elimina los archivos exportados a la galería, las copias que compartiste ni las copias en un teléfono enlazado. No tenemos nada que borrar, salvo lo que nos envíes, como un informe publicado en GitHub.

## Seguridad

Ninguna forma de guardar o enviar datos es totalmente segura, y no podemos garantizarlo.

## Menores

La app no está dirigida a menores de 13 años y no recopilamos a sabiendas sus datos personales. Si eres padre, madre o tutor y crees que tu hijo nos ha enviado datos personales, contáctanos y borraremos lo que tengamos.

## Cambios

Podemos actualizar esta política. Los cambios se publican en esta página con una fecha nueva.

## Contacto

Preguntas o sugerencias: https://github.com/HereLiesAz/GraffitiXR/issues
