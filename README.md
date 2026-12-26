# Traductor en vivo para Android (nombre provisional)

App Android que captura el audio de YouTube, lo traduce de inglés a español y lo reproduce con una voz en off, mientras el original sigue sonando bajito. Toda la inferencia ocurre en el teléfono.

**Estado:** hitos 1, 2 y 3 implementados, pendientes de validar en un teléfono real. Las casillas se marcan después de esas pruebas. En un Android emulado ya funcionan (ver [Simulación](#simulación)).

## Alcance del MVP

| Incluye | No incluye |
|---|---|
| Android 10 o superior (API 29), arm64 | iPhone |
| YouTube como objetivo; Twitch como extra | Llamadas (WhatsApp, Meet, Zoom): Android no permite capturarlas por esta vía |
| Inglés → español | Otros idiomas |
| Una voz fija en español | Clonar la voz original (versión 2) |
| Funcionamiento en segundo plano | Eludir el bloqueo de apps que impiden la captura |
| Inferencia local en CPU | Servidores o API en la nube |

Internet se usa solo para descargar los modelos la primera vez.

## Objetivos medibles

Son metas del proyecto, no resultados obtenidos.

- RAM total: 1,5 GB o menos. Límite absoluto: 2 GB.
- La voz empieza 2 s o menos después de que termina cada frase.
- 10 minutos seguidos sin cierres ni retraso creciente.
- La app nunca traduce su propia voz.

**Teléfono de prueba:** por definir (modelo, RAM y versión de Android).

## Arquitectura

```
YouTube
  → AudioPlaybackCapture
  → conversión a 16 kHz mono float32
  → Silero VAD (corta en frases)
  → Canary 180M Flash (voz en inglés → texto en español)
  → cola de frases
  → Pocket TTS (texto → voz fija en español)
  → AudioTrack → parlante, con el original atenuado
```

### Decisiones tomadas

1. **Kotlin nativo.** La captura, el servicio y el foco de audio son API de Android.
2. **sherpa-onnx como único motor.** Ejecuta VAD, Canary y Pocket TTS.
3. **Un servicio en primer plano** es dueño de la captura y mantiene los modelos cargados. No se cargan por frase.
4. **Hilos separados** para captura, transcripción y voz, unidos por colas con límite. La captura nunca espera a la inferencia.
5. **Se traduce por frases cerradas**, no palabra por palabra. Una pausa de 0,25 s cierra la frase; desde los 4 s se aceptan pausas más breves. Se eligió midiendo: ver [`docs/benchmarks.md`](docs/benchmarks.md).
6. **El original se atenúa, no se silencia.** Así no hacen falta ADB, Shizuku ni root.
7. **Cada motor va detrás de una interfaz**, para poder cambiar de modelo sin tocar el resto:

```kotlin
interface SpeechTranslator : AutoCloseable {
    /** Recibe PCM de 16 kHz mono y devuelve texto en español, vacío si no hay habla. */
    suspend fun translate(samples: FloatArray): String
}

interface SpeechSynthesizer : AutoCloseable {
    val sampleRate: Int
    /** Entrega audio por bloques a medida que se genera. */
    fun synthesize(text: String): Flow<FloatArray>
}
```

## Modelos

### Plan A (empezar por aquí)

| Función | Modelo | Descarga | RAM máxima |
|---|---|---|---|
| Detectar frases | Silero VAD | 0,6 MB | < 10 MB |
| Voz EN → texto ES | Canary 180M Flash, int8 | 207 MB | ~470 MB en un servidor |
| Texto → voz ES | Pocket TTS, español, 6 capas, int8 | 166 MB | ~600 MB en un servidor |

Las direcciones, versiones y sumas SHA-256 exactas están en `ModelCatalog.kt`. Con el discurso de medición, la descarga total es de 384 MB. Las mediciones están en [`docs/benchmarks.md`](docs/benchmarks.md).

- **sherpa-onnx 2.0.4:** las voces en español de Pocket TTS necesitan esa versión. El Pocket TTS que publica sherpa-onnx es solo en inglés.
- **Voz de referencia de 5 s:** con los 10 s completos, Pocket TTS usa cerca del doble de RAM y no se entiende mejor.
- **Pocket TTS no permite cambiar la velocidad al generar.** Se hace al reproducir.
- **Pocket TTS lee mal las cifras, las siglas y los símbolos.** `SpokenText.kt` los escribe con palabras antes de generar la voz: «25 %» pasa a «veinticinco por ciento». Los subtítulos no cambian.

### Plan B (si Canary es lento o traduce mal)

| Función | Modelo | Dato conocido |
|---|---|---|
| Voz EN → texto EN | Moonshine small | 0,6–0,76 GB de RAM en un Snapdragon 870 |
| Texto EN → texto ES | Bergamot (Firefox), con Foxlet Translate | ~37 MB por dirección |

Si Moonshine se usa, conviene hacerlo a través de sherpa-onnx: su AAR propia trae otra `libonnxruntime.so` y ambas chocan al empaquetar.

### Voz de respaldo

Piper en español, también con sherpa-onnx. Es más liviano, pero no clona voces. **Por resolver si hiciera falta:** sherpa-onnx 2.x ya no incluye el componente que convierte el texto en fonemas para Piper (espeak-ng), así que habría que aportarlo aparte.

## Detalles de Android

### Captura

- Requiere `RECORD_AUDIO`, el consentimiento de `MediaProjection` y un servicio en primer plano de tipo `mediaProjection`.
- En Android 14 o superior, el servicio debe estar iniciado antes de obtener la proyección, y hay que pedir consentimiento en cada sesión.
- Registrar `MediaProjection.Callback` y cerrar todo con orden en `onStop()`. El sistema o el usuario pueden cortar la proyección en cualquier momento, por ejemplo al bloquear la pantalla en versiones recientes.
- Capturar `USAGE_MEDIA`, `USAGE_GAME` y `USAGE_UNKNOWN`.
- Excluir el UID propio con `excludeUid()` para que la app no se escuche a sí misma.
- Si Android reinicia su servicio de audio, la grabación queda inservible (código -6). La app la vuelve a abrir con el mismo consentimiento. Desde Android 11 eso exige que el servicio declare también el tipo `microphone`: sin él, Android no deja empezar a grabar con otra app en pantalla. El micrófono no se usa.
- Una app que bloquea la captura entrega silencio, no un error. Hay que detectarlo y avisar al usuario.

### Atenuación

- Pedir foco con `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` al empezar a hablar y soltarlo cuando la cola quede vacía.
- Reproducir la traducción con `USAGE_ASSISTANT`.
- **Riesgo:** YouTube podría pausarse en vez de bajar el volumen.
- **Riesgo:** la copia capturada también podría llegar atenuada y empeorar la transcripción.
- **Alternativa:** si el original se pausa al pedir el foco, la app lo suelta y, por el resto de la sesión, baja a la mitad el volumen multimedia mientras habla. La voz sale por el canal de alarmas, con su propio volumen. Se baja a la mitad y no a 0, porque el original debe seguir oyéndose.
- En Android estándar la captura ocurre antes del volumen multimedia, y en el emulador bajarlo no cambió el nivel capturado. Hay que comprobarlo por fabricante.
- El volumen original se guarda antes de bajarlo. Si la app se cierra de golpe, se repone al volver a abrirla. Si el usuario lo mueve entretanto, se respeta.

### Subtítulos sobre YouTube

- Usan el permiso «Mostrar sobre otras apps» (`SYSTEM_ALERT_WINDOW`), que se concede a mano en Ajustes. Es opcional: sin él, los subtítulos salen en la app y en la notificación.
- En versiones recientes Android puede bloquear ese permiso a las apps instaladas desde un APK. Se habilita en Ajustes › Apps › Traductor en vivo › ⋮ › «Permitir ajustes restringidos».

### Retraso acumulado

Si la traducción no da abasto, esperan como máximo 15 s de audio: se descartan las frases más antiguas y el informe lo registra.

El español suele ser más largo que el inglés: con el discurso de medición, la voz dura 1,1 veces el original. Si la frase ya se atrasó o hay otras esperando, la voz acelera de a poco, hasta 1,25×. Si aun así no alcanza, se descartan las frases más antiguas (esperan como máximo unos 6 s de voz) y el informe lo registra.

**Límite de este diseño:** con alguien que habla sin pausas, una frase corta después de una larga tiene que esperar a que termine la voz anterior. En un servidor, con un discurso continuo, la voz empieza en 2,9 s de promedio y el 41 % de las frases cumple la meta de 2 s. El retraso no crece. Ver [docs/benchmarks.md](docs/benchmarks.md).

## Hitos

Cada hito debe cumplir su criterio en un teléfono real. El emulador no sirve para validar audio ni rendimiento. El hito 2 se adelantó a la validación del 1 porque no depende de la captura; el 4 sí depende de cómo reaccione YouTube.

### 1. Captura y atenuación, sin IA

- [ ] Botón para iniciar y detener, con notificación persistente.
- [ ] Capturar YouTube y mostrar el nivel de audio.
- [ ] Guardar 30 s en WAV para revisarlos (solo en compilación debug).
- [ ] Reproducir un WAV de prueba encima de YouTube y atenuar el original.
- [ ] Comparar el nivel capturado con y sin atenuación.

**Criterio:** funciona con la app en segundo plano, YouTube no se pausa, el WAV se entiende y no contiene la voz de prueba.

**Cómo probarlo:** iniciar la captura, abrir YouTube y tocar «Prueba 30 s» en la notificación. La prueba alterna 5 s sin voz y 5 s con voz, tres veces; guarda el WAV en `Descargas/TraductorEnVivo` (solo en debug) y muestra la diferencia de nivel. Se lanza desde la notificación porque YouTube puede pausarse al abrir otra app.

**Compilar:** `./gradlew assembleDebug` con JDK 17 o superior y el SDK de Android 36. El APK queda en `app/build/outputs/apk/debug/`.

### 2. Medición de modelos, sin captura

- [ ] Descargar modelos con progreso, reanudación y verificación SHA-256.
- [ ] Procesar un clip de voz en inglés de 5 minutos.
- [ ] Medir para Canary y Pocket TTS: tiempo de carga, factor de tiempo real (RTF), latencia por frase y RAM máxima.
- [ ] Repetir con ambos modelos trabajando a la vez.
- [ ] Guardar los resultados en `docs/benchmarks.md`, con modelo de teléfono y versión de Android.

**Criterio:** con ambos a la vez, cada etapa mantiene un RTF menor que 0,8 y la RAM total queda bajo 1,5 GB. Si Canary no cumple, pasar al plan B. Si falla Pocket TTS, probar Piper.

RTF = tiempo de cómputo ÷ duración del audio. Menor que 1 significa más rápido que el tiempo real.

**Cómo probarlo:** en la app, tocar «Hito 2: medir los modelos», descargar los modelos y tocar «Medir». Conviene cerrar otras apps, conectar el cargador y no cambiar de pantalla. «Compartir resultado» entrega el texto para `docs/benchmarks.md`.

### 3. Subtítulos en vivo

- [ ] Unir captura, VAD y traducción.
- [ ] Mostrar el texto en español en la app; la ventana flotante es opcional.
- [ ] Ajustar el corte de frases. Se partió con un máximo de 8 s por segmento y quedó en 4 s: ver [docs/benchmarks.md](docs/benchmarks.md).

**Criterio:** 10 minutos de YouTube sin cierres ni retraso creciente.

**Cómo probarlo:** descargar los modelos, permitir los subtítulos sobre YouTube, tocar «Iniciar» y ver un video en inglés durante 10 minutos o más. Al tocar «Detener», la app muestra un informe con el retraso de cada minuto. «Compartir resultado» incluye además los subtítulos.

### 4. Voz en off

- [ ] Conectar la cola con la voz y la atenuación.
- [ ] Aplicar el control de retraso.
- [ ] Medir temperatura y batería en una sesión de 30 minutos.

**Criterio:** se cumplen todos los objetivos medibles.

**Cómo probarlo:** elegir la voz, tocar «Iniciar», ver un video en inglés durante 30 minutos sin cargador y tocar «Detener». El informe dice si se cumplió el criterio e incluye el retraso de la voz, la batería y la temperatura.

### 5. Versión 2

- [ ] Clonación de voz opcional, solo con consentimiento de la persona.
- [ ] Más idiomas.
- [ ] Más apps y navegadores (probar Firefox primero).

## Simulación

GitHub ejecuta la app en Android 10, 14 y 16 emulados con cada cambio (`.github/workflows/pruebas.yml`). El módulo `reproductor` hace de YouTube: emite un tono y se comporta como una app normal, una que se pausa o una que bloquea la captura.

También reinicia el servicio de audio de Android para comprobar que la captura se retoma.

En Android 14, además descarga los modelos reales, hace una medición corta y comprueba el recorrido completo: el reproductor emite un discurso en inglés y los subtítulos en español aparecen encima, con la voz. Repite el recorrido con un reproductor que se pausa, para comprobar que la app lo hace seguir y repone el volumen.

Con un emulador o teléfono conectado se ejecuta igual: `./gradlew :app:connectedDebugAndroidTest`. Para incluir los modelos en otra versión de Android, agregar `-Pandroid.testInstrumentationRunnerArguments.modelos=si`.

Sirve para detectar errores en permisos, captura y foco. **No cumple el criterio de ningún hito**: no usa YouTube ni mide la calidad del audio o el rendimiento real.

Resultado en Android 11 emulado (26-12-2026):

- Android atenuó el original y la copia capturada mantuvo su nivel (−0,2 y −0,6 dB).
- La voz propia no quedó en la grabación.

## Lo que falta comprobar

| Duda | Dónde se resuelve |
|---|---|
| ¿YouTube baja el volumen o se pausa? La app resuelve los dos casos, pero falta verlo | Hito 1 |
| ¿Se cumplen los 2 s de la voz en un teléfono? | Hito 4 |
| ¿Se entiende la voz a 1,25× y con personas que hablan rápido? | Hito 4 |
| ¿La atenuación afecta el audio capturado? En el emulador, no | Hito 1, en un teléfono |
| Velocidad de Canary en un teléfono: no encontramos mediciones | Hito 2 |
| RAM real de ambos modelos en un teléfono (en un servidor, 1,1 GB) | Hito 2 |
| Calidad de Canary con música, ruido o varias voces | Hitos 2 y 3 |

## Estructura sugerida

```
app/src/main/java/.../
  ui/          pantalla principal y permisos
  service/     servicio en primer plano, ciclo de vida y subtítulo flotante
  audio/       captura, resampleo, reproducción y foco
  engine/      interfaces y motores (Canary, Pocket TTS, planes B)
  pipeline/    VAD, colas, control de retraso e informe de la sesión
  models/      descarga y verificación
  bench/       medición de los modelos
reproductor/   app que hace de YouTube en la simulación
docs/
  benchmarks.md
```

## Privacidad y licencias

- El código de este proyecto usa la [licencia MIT](LICENSE). Los modelos y las voces conservan la suya.
- El audio se procesa en memoria. No se guarda ni se envía, salvo el WAV de depuración. Los subtítulos se borran al iniciar otra captura o cerrar la app.
- La app descarga los modelos desde su origen; este repositorio no los incluye.
- **Canary 180M Flash**, de NVIDIA: CC BY 4.0. Se usa la conversión int8 publicada por el autor de sherpa-onnx.
- **Pocket TTS**, de Kyutai: CC BY 4.0. Se usa la exportación en español de [sunpebble/voices](https://huggingface.co/sunpebble/voices), con el codificador de voz de myned-ai/pocket-tts-greek. Sus condiciones prohíben clonar una voz sin consentimiento explícito.
- **Voces Andrea y Enrique:** CC0, del Unmute Voice Donation Project.
- **Discurso de medición:** mensaje de Barack Obama a estudiantes de Estados Unidos (2009). Solo se usa para medir y no se redistribuye.
- Foxlet Translate es MIT; Bergamot y los modelos de Mozilla son MPL-2.0.
- Antes de publicar, revisar la licencia de cada modelo y voz que se incluya.

## Referencias

- [Captura de audio en Android](https://developer.android.com/media/platform/av-capture)
- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)
- [Pocket TTS](https://github.com/kyutai-labs/pocket-tts)
- [Pocket TTS para Android](https://github.com/Glowing-Radiant/pocket-tts-android)
- [Voces de Pocket TTS en español para sherpa-onnx](https://huggingface.co/sunpebble/voices)
- [speech-android: RAM medida de Canary y otros modelos](https://github.com/soniqo/speech-android)
- [Foxlet Translate](https://github.com/yinvoke/foxlet-translate)
- [RootlessJamesDSP: ejemplo real de captura de otras apps](https://github.com/timschneeb/RootlessJamesDSP) (revisar su licencia antes de copiar código)
- [Medición de transcripción en un Snapdragon 870](https://github.com/davamix/ondevice-streaming-asr-bench)

## Instrucciones para Claude Code

1. Trabajar un hito a la vez. Un hito implementado no está cumplido hasta validarlo en un teléfono.
2. Antes de usar una API de sherpa-onnx, comprobarla en la versión instalada. No suponer nombres de clases ni de archivos.
3. No presentar como verificado algo que solo compiló. Pedir la prueba en el teléfono e indicar qué revisar.
4. Mantener la inferencia fuera del hilo principal y de los hilos de audio.
5. Actualizar este README cuando una prueba cambie una decisión.
