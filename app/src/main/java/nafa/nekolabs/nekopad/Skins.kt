package nafa.nekolabs.nekopad

enum class Arrange { PS, XBOX, DIGITAL, CUSTOM }

object Glyph {
    const val CROSS = "@cross"
    const val CIRCLE = "@circle"
    const val SQUARE = "@square"
    const val TRI = "@tri"
}

/** Urutan face: S (bawah), E (kanan), W (kiri), N (atas). */
class Skin(
    val name: String,
    val arrange: Arrange,
    val body: Int,
    val plate: Int,
    val ink: Int,
    val face: List<String>,
    val faceFill: List<Int>,
    val faceInk: List<Int>,
    val l1: String, val r1: String,
    val l2: String?, val r2: String?,
    val select: String?, val start: String?,
    val home: String?, val share: String?
)

object Skins {
    private val psInk = listOf(0xFF6CA8E0.toInt(), 0xFFE0626C.toInt(), 0xFFD59BC8.toInt(), 0xFF5CC8A0.toInt())
    private val psFace = listOf(Glyph.CROSS, Glyph.CIRCLE, Glyph.SQUARE, Glyph.TRI)
    private val xboxFill = listOf(0xFF4CA84C.toInt(), 0xFFC94040.toInt(), 0xFF3B73C9.toInt(), 0xFFD7B332.toInt())
    private val white = 0xFFFFFFFF.toInt()
    private val lightInk = 0xFFE8E8EC.toInt()
    private val darkInk = 0xFF22252B.toInt()

    private fun same(c: Int) = listOf(c, c, c, c)

    val all: List<Skin> = listOf(
        Skin("PS1", Arrange.DIGITAL, 0xFF8E9096.toInt(), 0xFF5B5E66.toInt(), lightInk,
            psFace, same(0xFF4A4D55.toInt()), psInk,
            "L1", "R1", "L2", "R2", "SELECT", "START", null, null),
        Skin("PS2", Arrange.PS, 0xFF1C1D22.toInt(), 0xFF3A3D45.toInt(), lightInk,
            psFace, same(0xFF2A2C32.toInt()), psInk,
            "L1", "R1", "L2", "R2", "SELECT", "START", null, null),
        Skin("PS3", Arrange.PS, 0xFF15161A.toInt(), 0xFF34363E.toInt(), lightInk,
            psFace, same(0xFF2A2C32.toInt()), psInk,
            "L1", "R1", "L2", "R2", "SELECT", "START", "PS", null),
        Skin("PS4", Arrange.PS, 0xFF202228.toInt(), 0xFF3B3E47.toInt(), lightInk,
            psFace, same(0xFF2A2C32.toInt()), psInk,
            "L1", "R1", "L2", "R2", "SHARE", "OPTIONS", "PS", "TOUCH"),
        Skin("PS5", Arrange.PS, 0xFFE6E8EE.toInt(), 0xFFC5C9D4.toInt(), darkInk,
            psFace, same(0xFFF5F6FA.toInt()), psInk,
            "L1", "R1", "L2", "R2", "CREATE", "OPTIONS", "PS", "TOUCH"),
        Skin("Xbox 360", Arrange.XBOX, 0xFF2A2B2E.toInt(), 0xFF4A4C52.toInt(), lightInk,
            listOf("A", "B", "X", "Y"), xboxFill, same(white),
            "LB", "RB", "LT", "RT", "BACK", "START", "X", null),
        Skin("Xbox One / Series", Arrange.XBOX, 0xFF1B1C1F.toInt(), 0xFF3A3C42.toInt(), lightInk,
            listOf("A", "B", "X", "Y"), xboxFill, same(white),
            "LB", "RB", "LT", "RT", "VIEW", "MENU", "X", "SHARE"),
        Skin("Nintendo Switch Pro", Arrange.XBOX, 0xFF3A3C3F.toInt(), 0xFF55585C.toInt(), lightInk,
            listOf("B", "A", "Y", "X"), same(0xFF6A6D72.toInt()), same(white),
            "L", "R", "ZL", "ZR", "-", "+", "HOME", "CAP"),
        Skin("SNES", Arrange.DIGITAL, 0xFFC9C8C4.toInt(), 0xFF8A8985.toInt(), darkInk,
            listOf("B", "A", "Y", "X"),
            listOf(0xFFE0B83A.toInt(), 0xFFB84040.toInt(), 0xFF4C9A55.toInt(), 0xFF4468B5.toInt()), same(white),
            "L", "R", null, null, "SELECT", "START", null, null),
        Skin("Generic", Arrange.XBOX, 0xFF16171B.toInt(), 0xFF33353C.toInt(), lightInk,
            listOf("A", "B", "X", "Y"), same(0xFF444750.toInt()), same(lightInk),
            "L1", "R1", "L2", "R2", "SELECT", "START", "HOME", null),
        Skin("Custom (atur sendiri)", Arrange.CUSTOM, 0xFF16171B.toInt(), 0xFF33353C.toInt(), lightInk,
            listOf("A", "B", "X", "Y"), same(0xFF444750.toInt()), same(lightInk),
            "L1", "R1", "L2", "R2", "SELECT", "START", "HOME", null)
    )
}
