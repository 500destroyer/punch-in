# PUNCH IN

App Android para grabar ideas de voz con punch-in sobre beats MP3 (importados desde Telegram), con mezcla de volumen y exportación rápida a MP3.

- Kotlin, sin dependencias de AndroidX. Audio con AudioTrack/AudioRecord en baja latencia, sincronizado con las marcas de tiempo del hardware.
- MP3 con jump3r (LAME en Java).
- APK compilado en `apk/`.

Compilar: `gradle assembleRelease` (con `local.properties` apuntando al SDK).
