# Política de Privacidad de GraffitiXR

**Última actualización:** 2026-12-25

HereLiesAZ creó la app GraffitiXR como una app de código fuente disponible (source-available) (consulta el archivo LICENSE del repositorio y docs/LICENSING.md para conocer los términos). Este SERVICIO lo proporciona HereLiesAZ sin coste alguno y está destinado a usarse tal cual.

Esta página se utiliza para informar a los visitantes sobre nuestras políticas relativas a la recopilación, el uso y la divulgación de Información Personal si alguien decide utilizar nuestro Servicio.

Si eliges utilizar nuestro Servicio, aceptas la recopilación y el uso de información en relación con esta política. La Información Personal que recopilamos se utiliza para prestar y mejorar el Servicio. No utilizaremos ni compartiremos tu información con nadie, excepto según se describe en esta Política de Privacidad.

## Recopilación y uso de información

Para ofrecerte una mejor experiencia al usar nuestro Servicio, es posible que te pidamos que nos proporciones cierta información de identificación personal, incluida, entre otra, la siguiente:

*   **Datos de la cámara:** La app requiere acceso a la cámara de tu dispositivo para mostrar la vista de Realidad Aumentada (RA), el modo Superposición, y para capturar imágenes de referencia de tus proyectos. Los datos de la cámara se procesan localmente en tu dispositivo y no se transmiten a nuestros servidores, a menos que elijas explícitamente compartir un archivo de proyecto. En el modo AR, Google interviene en dos cosas: ARCore procesa datos de la cámara para seguir el dispositivo, y los Cloud Anchors envían a Google datos de características visuales de tu pared (consulta «Cloud Anchors» más abajo).
*   **Almacenamiento / Fotos:** La app no solicita ningún permiso de almacenamiento. Las imágenes que añades llegan a través del selector de fotos o de archivos del sistema Android, que solo dan a la app acceso al archivo que eliges. Los proyectos se guardan en el almacenamiento privado de la app, y las imágenes exportadas se guardan en la galería de fotos de tu dispositivo.
*   **Datos de ubicación (opcional):** La app solo pide el permiso de ubicación cuando empiezas a capturar un objetivo de RA. Si lo concedes, el registro de captura de ese objetivo guarda dónde se tomó (latitud, longitud, altitud y precisión). Se guarda localmente en el archivo del proyecto y solo sale de tu dispositivo si tú mismo compartes o exportas ese archivo de proyecto. Link (compartir una sesión con un segundo dispositivo) nunca la envía: el otro dispositivo recibe el proyecto sin ninguna ubicación.

## Informes de fallos

La app publicada nunca sube un informe de fallos. Si falla o se recupera de un error interno, se escribe un informe en un archivo temporal de tu dispositivo y, la próxima vez que la abras, un diálogo ofrece **Compartir informe**. No se envía nada a menos que lo uses, y tú eliges a dónde va (correo, chat, etc.).

El informe contiene:

*   si el fallo fue fatal (la app se cerró) o recuperado (capturado, y la app siguió funcionando);
*   la fecha y hora del fallo;
*   el fabricante y modelo de tu dispositivo, y tu versión de Android;
*   el nombre de versión de la app;
*   la traza de pila (stack trace) de la excepción; y
*   hasta las últimas 1000 líneas de la salida logcat propia de la app (limitada al proceso de esta app, no registros de todo el sistema).

Solo las compilaciones de desarrollo (debug) tienen además una subida opcional en **Ajustes > Informes de fallos** (desactivada por defecto, y requiere un token de GitHub que introduces tú). Si se activa, el informe se registra como un **issue público** en github.com/HereLiesAz/GraffitiXR, visible para cualquiera.

## Proveedores de servicios

Podemos emplear empresas y personas de terceros por los siguientes motivos:

*   Para facilitar nuestro Servicio;
*   Para prestar el Servicio en nuestro nombre;
*   Para realizar servicios relacionados con el Servicio; o
*   Para ayudarnos a analizar cómo se utiliza nuestro Servicio.

El aislamiento del sujeto (eliminación de fondo) usa **U²-Net**, un modelo incluido en la app, íntegramente en tu dispositivo. No se descarga nada para ello y ninguna imagen sale del dispositivo.

Las **Líneas** dibujadas usan dos modelos más (Informative Drawings, unos 34 MB en total) que no vienen en la app. La primera vez que activas Líneas, o abres Aprendizaje mientras pintas, la app pregunta; si aceptas, se descargan de huggingface.co. Las solicitudes no llevan nada sobre ti ni tus proyectos; como en cualquier solicitud web, el servidor ve tu dirección IP. Después funcionan por completo en tu dispositivo, sin conexión.

En los dispositivos compatibles, el modo AR funciona con **Servicios de Google Play para RA (ARCore)**, proporcionados por Google LLC y regidos por la [Política de Privacidad de Google](https://policies.google.com/privacy). ARCore procesa fotogramas de la cámara y datos de los sensores de movimiento para seguir el dispositivo; consulta los [requisitos de privacidad de ARCore](https://developers.google.com/ar/develop/privacy-requirements) de Google para saber qué recopila. En dispositivos sin ARCore, la app usa su propio seguimiento y ARCore nunca interviene.

## Cloud Anchors

En dispositivos cuyo ARCore admite Cloud Anchors, una vez que has marcado los bordes de tu pared (**Contorno de superficie**) y la RA tiene un anclaje fiable, la app aloja un **Cloud Anchor** de ARCore para que en una visita posterior los bordes vuelvan a su sitio. El alojamiento envía a Google datos de características visuales de esa pared, tomados de la imagen de la cámara. Cuando vuelves a abrir un proyecto con un anclaje alojado, la app pide a ARCore que lo resuelva, lo que vuelve a enviar datos visuales de la cámara a Google.

Nada de esto ocurre hasta que lo permitas. La app pregunta la primera vez que marcas los bordes de una pared, y en **Ajustes → Privacidad → Cloud Anchors** puedes desactivarlo en cualquier momento. La app pide que el anclaje se conserve 1 día, o 365 días en las compilaciones que incluyen una clave de API de ARCore, y guarda el ID del anclaje en el archivo del proyecto. Consulta los [requisitos de privacidad de ARCore](https://developers.google.com/ar/develop/privacy-requirements) y la [Política de Privacidad](https://policies.google.com/privacy) de Google.

## Actualizaciones

La app busca una versión más reciente al arrancar, y ningún ajuste lo desactiva. Una instalación desde Google Play consulta a Google Play mediante su API de actualizaciones dentro de la app. Cualquier otra instalación pide a GitHub (api.github.com) la lista pública de versiones de este proyecto. La petición no lleva nada sobre tus proyectos; como en cualquier petición web, el servidor ve tu dirección IP. Si hay una versión más reciente, la app muestra un diálogo, y no se descarga ni instala nada a menos que tú decidas ir allí.

La pantalla de Ajustes tiene además la entrada **Abrir la página de versiones**, que abre github.com/HereLiesAz/GraffitiXR/releases en tu navegador.

## Seguridad

Valoramos tu confianza al proporcionarnos tu Información Personal, por lo que nos esforzamos por utilizar medios comercialmente aceptables para protegerla. Pero recuerda que ningún método de transmisión por Internet, ni de almacenamiento electrónico, es 100 % seguro y fiable, y no podemos garantizar su seguridad absoluta.

## Enlaces a otros sitios

Este Servicio puede contener enlaces a otros sitios. Si haces clic en un enlace de terceros, se te dirigirá a ese sitio. Ten en cuenta que estos sitios externos no son operados por nosotros. Por lo tanto, te recomendamos encarecidamente que revises la Política de Privacidad de esos sitios web. No tenemos control ni asumimos responsabilidad alguna por el contenido, las políticas de privacidad o las prácticas de sitios o servicios de terceros.

## Privacidad de los menores

Estos Servicios no están dirigidos a menores de 13 años. No recopilamos a sabiendas información de identificación personal de menores de 13 años. En caso de descubrir que un menor de 13 años nos ha proporcionado información personal, la eliminaremos inmediatamente de nuestros servidores. Si eres madre, padre o tutor y sabes que tu hijo o hija nos ha proporcionado información personal, ponte en contacto con nosotros para que podamos tomar las medidas necesarias.

## Cambios a esta Política de Privacidad

Podemos actualizar nuestra Política de Privacidad de vez en cuando. Por ello, te recomendamos revisar esta página periódicamente por si hay cambios. Te notificaremos cualquier cambio publicando la nueva Política de Privacidad en esta página.

Esta política es efectiva desde el 2024-01-01

## Contáctanos

Si tienes preguntas o sugerencias sobre nuestra Política de Privacidad, no dudes en contactarnos en https://github.com/HereLiesAz/GraffitiXR/issues.


---
*Documentación actualizada el 2026-09-04: esta página era un documento distinto y mucho más breve que la política de privacidad real de la app, sin la estructura ni los apartados legales del documento en inglés — reescrita íntegramente a partir de `docs/en/PRIVACY_POLICY.md`. Se añadió la sección de Informes de fallos, dejando claro que el envío es opcional (opt-in) y está desactivado por defecto (Ajustes > Informes de fallos), y no automático ni sin consentimiento. Se añadió la sección de Comprobaciones de actualizaciones, aclarando que la llamada a la API de GitHub (api.github.com) solo ocurre cuando el usuario pulsa "Buscar actualizaciones" en Ajustes. Se corrigió la descripción de la licencia (código fuente disponible, no de código abierto).*

*Documentación actualizada el 2026-12-25: se informa del alojamiento y la resolución de Cloud Anchors de ARCore; se corrigen las secciones de actualizaciones (la app sí comprueba al arrancar) y de informes de fallos (las versiones publicadas nunca suben informes).*

*Actualizado el 2026-12-29: Cloud Anchors está desactivado hasta que lo permitas.*
