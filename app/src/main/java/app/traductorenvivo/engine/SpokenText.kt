package app.traductorenvivo.engine

/**
 * Deja el texto como Pocket TTS lo pronuncia bien. Las cifras, las siglas y los símbolos los lee mal:
 * «Nací en 1994» suena a otra cosa, pero «mil novecientos noventa y cuatro» sale perfecto.
 */
object SpokenText {
    private const val NUMBER = """\d{1,3}(?:[.,]\d{3})+(?!\d)|\d+(?:[.,]\d+)?"""
    private val TIME = Regex("""\b(\d{1,2}):(\d{2})\b""")
    private val ORDINAL = Regex("""\b(\d{1,2})\s?\.?([ºª°])""")
    private val MONEY = Regex("""([$€£])\s?($NUMBER)(?:\s(mil|millón|millones|billones)\b)?""")
    private val RANGE = Regex("""(?<=\d)\s?[-–]\s?(?=\d)""")
    private val LETTER_DIGIT = Regex("""(?<=\p{L})-?(?=\d)|(?<=\d)-?(?=\p{L})""")
    private val COUNTED = Regex("""($NUMBER)(?:\s+(\p{L}+))?""")
    private val ACRONYM = Regex("""\b(?:\p{Lu}{2,6}|[B-DF-HJ-NP-TV-XZ])\b""")
    private val ROMAN = Regex("""(X{0,3})(IX|IV|V?I{0,3})""")

    private val WORDS = listOf(
        """\bEE\.?\s?UU\.?|\bEEUU\b|\bUSA\b""" to "Estados Unidos",
        """\bDr\.""" to "doctor", """\bDra\.""" to "doctora",
        """\bSr\.""" to "señor", """\bSra\.""" to "señora",
        """\betc\.""" to "etcétera", """\bvs\b\.?""" to "contra",
        """(?<=\d)\s?km/h\b""" to " kilómetros por hora",
        """(?<=\d)\s?km\b""" to " kilómetros",
        """(?<=\d)\s?kg\b""" to " kilos",
        """\s?%""" to " por ciento", """\s?&\s?""" to " y ", """\s?\+\s?""" to " más ", """\s?=\s?""" to " igual a ",
    ).map { (pattern, word) -> Regex(pattern) to word }

    fun normalize(text: String): String {
        var result = if (text.none(Char::isLowerCase)) sentenceCase(text) else text
        for ((pattern, word) in WORDS) result = pattern.replace(result, word)
        result = TIME.replace(result) { time ->
            val (hour, minute) = time.destructured
            val minutes = if (minute == "00") "" else " y ${cardinal(minute.toLong())}"
            agree(cardinal(hour.toLong()), "horas") + minutes
        }
        result = ORDINAL.replace(result) { ordinal(it.groupValues[1].toInt(), feminine = it.groupValues[2] == "ª") }
        result = MONEY.replace(result) { money ->
            val (symbol, amount, scale) = money.destructured
            val one = amount == "1" && scale.isEmpty()
            val currency = when (symbol) {
                "€" -> if (one) "euro" else "euros"
                "£" -> if (one) "libra" else "libras"
                else -> if (one) "dólar" else "dólares"
            }
            val link = if (scale.startsWith("mill") || scale == "billones") "de " else ""
            "$amount ${if (scale.isEmpty()) "" else "$scale $link"}$currency"
        }
        result = RANGE.replace(result, " a ")
        result = LETTER_DIGIT.replace(result, " ")
        result = COUNTED.replace(result) { match ->
            val (number, next) = match.destructured
            if (next.isEmpty()) spell(number) else "${agree(spell(number), next)} $next"
        }
        result = ACRONYM.replace(result) { acronym(it.value) }
        return tidy(result)
    }

    /**
     * El motor genera cada parte completa antes de entregar audio. Con una primera parte corta la voz
     * empieza antes. Solo corta donde se haría una pausa al hablar.
     */
    fun pieces(text: String): List<String> {
        if (text.length <= FIRST_PIECE.last) return listOf(text)
        val cut = listOf(PAUSE, CONNECTOR).firstNotNullOfOrNull { pattern ->
            pattern.findAll(text).map { it.range.first }.firstOrNull { it in FIRST_PIECE }
        }
        if (cut == null || text.length - cut < FIRST_PIECE.first) return listOf(text)
        return listOf(text.substring(0, cut).trimEnd(',', ';', ':', ' '), text.substring(cut).trimStart(',', ';', ':', '.', ' '))
    }

    private val FIRST_PIECE = 20..70
    private val PAUSE = Regex("""(?<=[,;:.!?])\s""")
    private val CONNECTOR = Regex("""\s(?=(?:y|o|que|porque|pero|para|cuando|donde|como|si|por|con)\s)""")

    private fun sentenceCase(text: String) = text.lowercase().replaceFirstChar(Char::uppercase)

    private fun spell(number: String): String {
        if (Regex("""\d{1,3}(?:[.,]\d{3})+""").matches(number)) return whole(number.filter(Char::isDigit))
        val parts = number.split('.', ',')
        return if (parts.size == 1) whole(parts[0]) else "${whole(parts[0])} coma ${whole(parts[1])}"
    }

    /** Con ceros a la izquierda o demasiado largo, dígito por dígito. */
    private fun whole(digits: String): String =
        if (digits.length > 12 || digits.length > 1 && digits[0] == '0') {
            digits.map { cardinal(it.digitToInt().toLong()) }.joinToString(" ")
        } else {
            cardinal(digits.toLong())
        }

    private fun cardinal(n: Long): String = when {
        n < 30 -> UNITS[n.toInt()]
        n < 100 -> TENS[(n / 10).toInt()] + if (n % 10 == 0L) "" else " y ${UNITS[(n % 10).toInt()]}"
        n == 100L -> "cien"
        n < 1_000 -> join(HUNDREDS[(n / 100).toInt()], n % 100)
        n < 2_000 -> join("mil", n % 1_000)
        n < 1_000_000 -> join("${shorten(cardinal(n / 1_000))} mil", n % 1_000)
        n < 2_000_000 -> join("un millón", n % 1_000_000)
        else -> join("${shorten(cardinal(n / 1_000_000))} millones", n % 1_000_000)
    }

    private fun join(head: String, rest: Long) = if (rest == 0L) head else "$head ${cardinal(rest)}"

    /** «veintiuno» → «veintiún», «treinta y uno» → «treinta y un». */
    private fun shorten(number: String) = when {
        number.endsWith("veintiuno") -> number.dropLast(3) + "ún"
        number.endsWith("uno") -> number.dropLast(1)
        else -> number
    }

    /** Concuerda el número con la palabra que sigue: «un libro», «veintiuna horas», «doscientas personas». */
    private fun agree(number: String, next: String): String {
        val word = next.lowercase()
        if (word in NOT_COUNTED) return number
        val feminine = (word.endsWith("a") || word.endsWith("as")) && word.removeSuffix("s") !in MASCULINE_IN_A
        if (!feminine) return shorten(number)
        return number.replace(Regex("uno$"), "una").replace("cientos", "cientas").replace("quinientos", "quinientas")
    }

    private fun ordinal(n: Int, feminine: Boolean): String {
        val word = ORDINALS.getOrNull(n - 1) ?: return cardinal(n.toLong())
        return if (feminine) word.dropLast(1) + "a" else word
    }

    private fun acronym(letters: String): String {
        val roman = ROMAN.matchEntire(letters)
        if (letters.length > 1 && roman != null) {
            val (tens, units) = roman.destructured
            return cardinal(tens.length * 10L + ROMAN_UNITS.indexOf(units))
        }
        fun vowel(c: Char) = c in "AEIOUÁÉÍÓÚ"
        val readable = letters.length > 2 && letters.any(::vowel) &&
            letters.take(2).any(::vowel) && letters.takeLast(2).any(::vowel)
        return if (readable) sentenceCase(letters) else letters.map { LETTERS[it] ?: it.lowercase() }.joinToString(" ")
    }

    private fun tidy(text: String): String = text
        .replace(Regex("""["“”«»*_#\[\]{}]"""), "")
        .replace(Regex("""…|\.{2,}"""), ".")
        .replace(Regex("""\s*[()—–]\s*|\s+-\s+"""), ", ")
        .replace(Regex("""\s+([,.;:!?])"""), "$1")
        .replace(Regex("""[,;:](?:\s*[,;:])+"""), ",")
        .replace(Regex(""",\s*(?=[.!?])"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim(' ', ',', ';', ':')

    private val UNITS = (
        "cero uno dos tres cuatro cinco seis siete ocho nueve diez once doce trece catorce quince dieciséis " +
            "diecisiete dieciocho diecinueve veinte veintiuno veintidós veintitrés veinticuatro veinticinco " +
            "veintiséis veintisiete veintiocho veintinueve"
        ).split(' ')
    private val TENS = " ,,,treinta,cuarenta,cincuenta,sesenta,setenta,ochenta,noventa".split(',')
    private val HUNDREDS = (
        " ,ciento,doscientos,trescientos,cuatrocientos,quinientos,seiscientos,setecientos,ochocientos,novecientos"
        ).split(',')
    private val ORDINALS =
        "primero segundo tercero cuarto quinto sexto séptimo octavo noveno décimo".split(' ')
    private val ROMAN_UNITS = listOf("", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX")
    private val NOT_COUNTED =
        "por de del y o u e a al en con coma que es para sobre entre menos más punto si no se ya".split(' ').toSet()
    private val MASCULINE_IN_A = "día problema sistema programa tema idioma planeta mapa".split(' ').toSet()
    private val LETTERS = mapOf(
        'B' to "be", 'C' to "ce", 'D' to "de", 'F' to "efe", 'G' to "ge", 'H' to "hache", 'J' to "jota",
        'K' to "ka", 'L' to "ele", 'M' to "eme", 'N' to "ene", 'Ñ' to "eñe", 'P' to "pe", 'Q' to "cu",
        'R' to "erre", 'S' to "ese", 'T' to "te", 'V' to "uve", 'W' to "doble uve", 'X' to "equis",
        'Y' to "i griega", 'Z' to "zeta",
    )
}
