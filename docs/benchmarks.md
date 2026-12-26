# Mediciones de los modelos

Criterio del hito 2: con Canary y Pocket TTS trabajando a la vez, cada uno con un RTF menor que 0,8 y la RAM total bajo 1,5 GB. **Solo cuentan los teléfonos reales.**

RTF = tiempo de cómputo ÷ duración del audio. Menor que 1 es más rápido que el tiempo real.

## Teléfonos

Todavía no hay resultados.

Para agregar uno: abrir la app, tocar **Hito 2: medir los modelos**, descargar los modelos, tocar **Medir** y pegar aquí el texto de **Compartir resultado**.

## Qué hace la medición

1. Corta en frases un discurso en inglés de 5 min 34 s.
2. Traduce todas las frases con Canary.
3. Genera la voz de 15 frases con Pocket TTS.
4. Repite con los dos modelos a la vez y sin pausas. Es más exigente que el uso real, donde las frases llegan de a una.

La espera de Canary es lo que tarda en traducir una frase completa. La de Pocket TTS es lo que tarda en entregar el primer trozo de voz. Los tiempos de carga incluyen preparar la voz. La RAM es la de todo el proceso, muestreada cada 50 ms.

Cada modelo usa 2 hilos. Pocket TTS usa la voz Andrea con 5 s de referencia y 2 pasos.

## Referencia en un servidor (no cumple ningún criterio)

Xeon de 2,3 GHz con 4 núcleos, sherpa-onnx 2.0.4 desde Python, 26-12-2026. Sirvió para elegir la configuración antes de llevarla a la app.

| Ambos a la vez | RTF | Espera media | Peor espera | RAM máxima |
|---|---|---|---|---|
| Canary | 0,15 | 0,81 s | 1,80 s | 1141 MB |
| Pocket TTS | 0,19 | 0,62 s | 1,35 s | (la misma) |

## Referencia en Android 14 emulado (no cumple ningún criterio)

Emulador de GitHub, versión corta con 5 frases, 26-12-2026. Confirma que los modelos funcionan dentro de la app.

| Ambos a la vez | RTF | Espera media | Peor espera | RAM máxima |
|---|---|---|---|---|
| Canary | 0,40 | 1,78 s | 3,82 s | 1111 MB |
| Pocket TTS | 0,40 | 1,43 s | 1,95 s | (la misma) |

**Atención al retraso:** cumplir el RTF no asegura la meta de 2 s. Con estos tiempos la voz empezaría unos 3,6 s después de cada frase; en el servidor, 1,8 s.

## Cómo se eligió la configuración

### Duración de la voz de referencia

La RAM de Pocket TTS depende de cuántos segundos de voz recibe como ejemplo. El error compara el texto original con lo que Canary entiende al escuchar la voz generada, en 6 frases y con 2 pasos.

| Referencia | RAM de Pocket TTS | Error con Andrea | Error con Enrique |
|---|---|---|---|
| 10 s | 1176 MB | 0,0 % | 0,0 % |
| **5 s** | **594 MB** | **0,0 %** | **1,4 %** |
| 3 s | 455 MB | 1,4 % | 1,4 % |

### Sesión larga

El código de la app, con los modelos reales y el mismo discurso repetido, recibió audio en tiempo real en el servidor durante 11,1 minutos: 104 frases, 1,0 s de retraso medio, 2,4 s el peor, 679 MB de RAM y ningún audio saltado. El retraso medio de cada minuto se mantuvo entre 0,7 y 1,5 s. Solo incluye subtítulos, sin voz.

### Sesión larga con voz

La misma prueba con los dos modelos, la voz Andrea y frases de 4 s como máximo: 11,4 minutos y 130 frases. El altavoz se simula, así que no mide el retraso propio de Android.

| | Con los silencios del motor | Con los silencios recortados |
|---|---|---|
| Retraso medio de la voz | 4,2 s | **2,9 s** |
| Mediana | 4,1 s | **2,4 s** |
| El peor | 9,0 s | **7,8 s** |
| Empiezan en 2 s o menos | 22 % | **41 %** |
| Frases sin voz | 0 | **0** |
| RAM máxima | 1216 MB | **1229 MB** |

- **No cumple la meta de 2 s**, ni siquiera en un servidor. Las frases que no esperan a la anterior empiezan en 1,5 s; el resto del retraso es esperar a que termine la voz anterior.
- El retraso no crece: cada minuto promedia entre 1,7 y 3,8 s, y el último, 2,0 s.
- Pocket TTS deja hasta 1 s de silencio al final de cada parte. sherpa-onnx lo acorta en el resultado final, pero no en los bloques que entrega en vivo, así que lo hace `SilenceTrimmer.kt`.
- Canary entendió la voz con un error de 5 % antes del recorte y 6 % después, contando los nombres propios. La diferencia es pequeña y las muestras no son idénticas.

### Corte de frases

Se comparó sobre el mismo discurso, transcrito en inglés para ver dónde caen los cortes. Es una sola persona que habla pausado: con videos más rápidos puede cambiar.

Para los subtítulos se eligió 0,25 s de pausa y 8 s de máximo. Al agregar la voz se bajó a 4 s: ver la tabla siguiente.

| Pausa que cierra | Máximo | Frases | Largo medio | Empiezan a medias |
|---|---|---|---|---|
| **0,25 s** | **8 s** | **53** | **5,1 s** | **3 %** |
| 0,35 s | 8 s | 50 | 5,4 s | 8 % |
| 0,50 s | 8 s | 48 | 5,7 s | 6 % |
| 0,70 s | 8 s | 42 | 6,6 s | 14 % |
| 0,35 s | 6 s | 58 | 4,7 s | 5 % |
| 0,25 s | 12 s | 46 | 6,0 s | 2 % |

Con 12 s de máximo se corta un poco mejor, pero hay frases de 15 s y el subtítulo llega demasiado tarde. Las mediciones de RTF en el servidor se hicieron con 0,35 s.

### Largo de frase y retraso de la voz

Una frase no puede empezar a oírse hasta que termine la anterior, así que las frases largas atrasan a las que siguen. Es una simulación con los tiempos medidos en el servidor para cada frase, y con esos tiempos duplicados para imitar un equipo más lento. Incluye el control de velocidad de la app. Es algo optimista: con 4 s, la sesión real dio 2,9 s de retraso medio y no 2,5 s.

| Máximo | Frases | Retraso medio | Peor | Con el doble de tiempo: medio | Peor |
|---|---|---|---|---|---|
| 8 s | 53 | 3,7 s | 9,7 s | 5,1 s | 11,9 s |
| 5,5 s | 58 | 2,9 s | 9,8 s | 4,0 s | 10,9 s |
| **4 s** | **64** | **2,5 s** | **6,5 s** | **3,6 s** | **8,3 s** |

Se compararon las traducciones en los tramos donde cambia el corte. Con 4 s la proporción de frases que empiezan a medias no cambia (7 %). Algunas quedan mejor y otras pierden el final.

### Calidad de la traducción

La traducción del discurso se entiende, con errores que conviene tener presentes para el hito 3:

- Mezcla «tú» y «usted» entre frases, porque cada una se traduce sin ver las anteriores.
- Algunas frases salen literales: «Solo un año más para ir».
- A veces el corte cae en mitad de una oración y la continuación pierde sentido.
- La frase más larga duró 11,9 s: el máximo de 8 s es una preferencia del detector, no un corte exacto.
