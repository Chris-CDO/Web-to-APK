# Web a APK

App Android que genera APKs de aplicaciones web (WebView) en el propio teléfono.

- `app/`: generador (interfaz en `ui/`, Material UI).
- `template/`: app WebView base que se personaliza con nombre y link.
- `app/src/.../ApkBuilder.java`: edita el manifest, empaqueta y firma (APK v2).

Compilar en Ubuntu:

    sudo apt install aapt apksigner zipalign dalvik-exchange android-sdk-platform-23 zip
    ./build.sh

La primera compilación crea `keystore/webaapk.keystore`. Conservalo: sin la misma
clave no se puede actualizar la app instalada.

## GitHub Actions

El workflow `.github/workflows/build-apk.yml` compila en cada push a `main` o `master`,
o manualmente desde Actions > Compilar APK > Run workflow. El APK queda en los
artefactos de la ejecución.

Para firmar siempre con la misma clave, creá el secret `KEYSTORE_BASE64`
(Settings > Secrets and variables > Actions) con el keystore en base64:

    base64 -w0 keystore/webaapk.keystore

## Logo y actualizaciones

El ícono de cada app generada se toma del sitio (manifest, apple-touch-icon o favicon;
los SVG no se admiten). Si no hay uno legible, se usa la inicial del nombre.
También se puede elegir una foto, que se recorta al centro en formato cuadrado.

Al generar cada APK se pueden habilitar cámara, micrófono y ubicación. Android solicita
su autorización en cada APK cuando el sitio los necesita o se abre la cámara; solo se
aceptan solicitudes del mismo origen que la página abierta. Los campos para subir imágenes
ofrecen un selector explícito para cámara y galería.
La barra de estado puede usar un color manual o seguir el fondo (incluidos degradados)
visible en la parte superior de la página mientras se desplaza.
La WebView conserva almacenamiento web, acepta cookies de terceros para flujos de inicio
de sesión y las escribe a disco cuando la aplicación pasa a segundo plano.

Con el secret `KEYSTORE_BASE64`, el workflow publica cada compilación en Releases con una
versión mayor. La app avisa cuando hay una nueva y permite descargarla. La búsqueda dentro
de la app requiere que el repositorio sea público.
