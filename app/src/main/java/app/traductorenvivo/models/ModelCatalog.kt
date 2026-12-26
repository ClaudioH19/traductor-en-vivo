package app.traductorenvivo.models

/** Archivo fijado a una versión exacta. [sha256] se comprueba después de cada descarga. */
data class ModelFile(val path: String, val url: String, val size: Long, val sha256: String)

/** Modelos del plan A. Todas las direcciones apuntan a un commit o versión concretos. */
object ModelCatalog {
    private const val HUGGING_FACE = "https://huggingface.co"
    private const val CANARY = "$HUGGING_FACE/csukuangfj/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8" +
        "/resolve/9077164e0d3dd1d5353743e89ceaa1d3a770838c"
    private const val POCKET = "$HUGGING_FACE/sunpebble/voices/resolve/5449e5849eff68d84abd04d389006a260f23cc2b/es"
    private const val SAMPLES = "$HUGGING_FACE/csukuangfj/vad/resolve/fba88cd2e921609e7675c3aaf51e0b9b295da4bc"

    const val CANARY_DIRECTORY = "canary"
    const val POCKET_DIRECTORY = "pocket-es"
    const val VAD_PATH = "silero_vad.onnx"

    /** Discurso en inglés de 5 min 34 s, solo para medir. */
    const val SPEECH_PATH = "medicion/discurso.wav"

    val files = listOf(
        ModelFile(
            VAD_PATH, "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
            643_854, "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
        ),
        ModelFile(
            "$CANARY_DIRECTORY/encoder.int8.onnx", "$CANARY/encoder.int8.onnx",
            132_678_643, "7a75b4e2a5857a6dcc0819503bbe3fad66943db4a3ccf21d3f27c633667d303f",
        ),
        ModelFile(
            "$CANARY_DIRECTORY/decoder.int8.onnx", "$CANARY/decoder.int8.onnx",
            74_437_848, "e41a2ab9c0c2fe81a1e8ade5a45fb02a74bc4db7d1f91b89a54a25e2cf79cba2",
        ),
        ModelFile(
            "$CANARY_DIRECTORY/tokens.txt", "$CANARY/tokens.txt",
            53_555, "2dae6fc7815f9640645e0c765522b278ee0cef49b482d91f6913e334628d3e77",
        ),
        ModelFile(
            "$POCKET_DIRECTORY/lm_main.int8.onnx", "$POCKET/lm_main.int8.onnx",
            76_029_518, "2b35b4726a796566f44d8593c31c36741e2b3665c81d34ed9366dea7fd20daac",
        ),
        ModelFile(
            "$POCKET_DIRECTORY/lm_flow.int8.onnx", "$POCKET/lm_flow.int8.onnx",
            10_220_691, "ecb677bef7aea0bc8aa4af1c6e9cf1b00fc3a187bb6d7c1c9e8ebca1f3c6d458",
        ),
        ModelFile(
            "$POCKET_DIRECTORY/encoder.onnx", "$POCKET/encoder.onnx",
            39_538_369, "e5c5f431d112b79951bd6451dcabe4f871743973284461b904f154df84d0f7f6",
        ),
        ModelFile(
            "$POCKET_DIRECTORY/decoder.int8.onnx", "$POCKET/decoder.int8.onnx",
            22_693_618, "7affe623fe702d645319de1e6f05bea5def3a65920ff0e6135bdef6b4b7b413e",
        ),
        ModelFile(
            "$POCKET_DIRECTORY/text_conditioner.onnx", "$POCKET/text_conditioner.onnx",
            16_390_355, "717258e197e578b109962d645bc8ec3e17b7723193683d191b2fca3881323177",
        ),
        ModelFile(
            "$POCKET_DIRECTORY/vocab.json", "$POCKET/vocab.json",
            75_301, "e9d81f1bceecfc1b19c08f44844f7c7f95b1fd1b6f72c7c50a20370d9cd7d1ce",
        ),
        ModelFile(
            "$POCKET_DIRECTORY/token_scores.json", "$POCKET/token_scores.json",
            129_132, "1f79a4269f4715d97a5f9479f494cde5ad105c484ad6b03d09fb5aa3a8ea2c24",
        ),
        ModelFile(
            "$POCKET_DIRECTORY/andrea.wav", "$POCKET/speakers/andrea.wav",
            480_044, "e1c481dea905c9462d598434e3c6ea336d1c9dd10d4796c8697dbf253149daf4",
        ),
        ModelFile(
            "$POCKET_DIRECTORY/enrique.wav", "$POCKET/speakers/enrique.wav",
            480_044, "cc94fb71416eef38008a075e696a44b4136a14d80bd3804a4ed0d25476c0c3db",
        ),
        ModelFile(
            SPEECH_PATH, "$SAMPLES/Obama.wav",
            10_695_582, "77b34b85923c7cb3e82670b8afc70b5d2dfce0477769c6bfa85d2722701c6d57",
        ),
    )
}
