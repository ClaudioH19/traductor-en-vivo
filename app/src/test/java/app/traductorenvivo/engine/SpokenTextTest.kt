package app.traductorenvivo.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenTextTest {
    private fun check(vararg cases: Pair<String, String>) =
        cases.forEach { (written, spoken) -> assertEquals(spoken, SpokenText.normalize(written)) }

    @Test fun `numeros`() = check(
        "Nací en 1994 y pagué 25 dólares por 3 libros." to
            "Nací en mil novecientos noventa y cuatro y pagué veinticinco dólares por tres libros.",
        "0, 16, 21, 30, 100, 101 y 555" to "cero, dieciséis, veintiuno, treinta, cien, ciento uno y quinientos cincuenta y cinco",
        "1.000, 2,021 y 1.500.000" to "mil, dos mil veintiuno y un millón quinientos mil",
        "31.000.000 personas" to "treinta y un millones personas",
        "Son 21.000." to "Son veintiún mil.",
        "3,14 y 0.05" to "tres coma catorce y cero coma cero cinco",
        "Agente 007" to "Agente cero cero siete",
        "Entre 5-10 días" to "Entre cinco a diez días",
    )

    @Test fun `concordancia`() = check(
        "1 libro, 1 hora, 21 años, 31 semanas" to "un libro, una hora, veintiún años, treinta y una semanas",
        "200 personas y 500 casas" to "doscientas personas y quinientas casas",
        "1 de cada 5" to "uno de cada cinco",
        "21 días y 200 problemas" to "veintiún días y doscientos problemas",
    )

    @Test fun `simbolos, dinero y horas`() = check(
        "El 80% gastó $1,500 en 2023." to "El ochenta por ciento gastó mil quinientos dólares en dos mil veintitrés.",
        "Costó $3 millones, luego €1 y £20." to "Costó tres millones de dólares, luego un euro y veinte libras.",
        "Son las 10:30, no la 1:00." to "Son las diez y treinta, no la una.",
        "El 1.º y la 2ª" to "El primero y la segunda",
        "Va a 120 km/h" to "Va a ciento veinte kilómetros por hora",
    )

    @Test fun `siglas`() = check(
        "La NASA, el FBI y la IA" to "La Nasa, el efe be i y la i a",
        "Usa GPT-4, MP3 y 5G" to "Usa ge pe te cuatro, eme pe tres y cinco ge",
        "El Dr. Smith vive en EE.UU. desde el siglo XXI" to "El doctor Smith vive en Estados Unidos desde el siglo veintiuno",
        "Luis XIV y Juan Pablo II" to "Luis catorce y Juan Pablo dos",
        "ESTO ES IMPORTANTE." to "Esto es importante.",
        "Y a mí, ¿qué?" to "Y a mí, ¿qué?",
    )

    @Test fun `puntuacion que confunde a la voz`() = check(
        "Dijo: \"No es un picnic\"." to "Dijo: No es un picnic.",
        "Es rápido — muy rápido (casi siempre)… ¿verdad?" to "Es rápido, muy rápido, casi siempre. ¿verdad?",
        "«Hola»..." to "Hola.",
        "franco-alemán" to "franco-alemán",
    )

    @Test fun `la primera parte es corta y no se pierde texto`() {
        val long = "Y para aquellos de ustedes en el jardín de infantes, o comenzando la secundaria, es su primer día."
        val pieces = SpokenText.pieces(long)
        assertEquals(listOf("Y para aquellos de ustedes en el jardín de infantes", "o comenzando la secundaria, es su primer día."), pieces)
        assertEquals(
            listOf("Quiero agradecer mucho a la escuela", "por ser un anfitrión tan excepcional con todos nosotros."),
            SpokenText.pieces("Quiero agradecer mucho a la escuela por ser un anfitrión tan excepcional con todos nosotros."),
        )
        for (whole in listOf("Vale.", "a".repeat(200), "Una frase corta, sin cortes.")) {
            assertEquals(listOf(whole), SpokenText.pieces(whole))
        }
        assertTrue(SpokenText.pieces("").single().isEmpty())
    }
}
