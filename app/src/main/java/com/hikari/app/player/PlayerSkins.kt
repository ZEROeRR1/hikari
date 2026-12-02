package com.hikari.app.player

object PlayerSkins {

    const val DEFAULT = "default"
    const val GLASS = "glass"
    const val MINIMAL = DEFAULT
    const val CINEMA = DEFAULT
    const val NEON = DEFAULT
    const val TV = DEFAULT
    const val TESTING = DEFAULT

    val ALL = listOf(DEFAULT)

    const val FALLBACK = DEFAULT

    fun normalize(key: String?): String = DEFAULT

    fun isFlat(key: String?): Boolean = false

    fun label(key: String?): String = "Default"

    fun description(key: String?): String =
        "Clean frosted glass HUD with glowing green transport and pill controls"

    @Volatile
    private var currentKey: String = FALLBACK

    fun setCurrent(key: String?) {
        currentKey = DEFAULT
    }

    fun current(): String = DEFAULT

    class SkinSpec(
        val topBarBackground: Int,
        val bottomBarBackground: Int,
        val pillBackground: Int,
        val pillTextDp: Float,
        val pillPadH: Int,
        val pillPadV: Int,
        val pillMargin: Int,
        val accentPillRadius: Float,
        val playTreatment: PlayTreatment,
        val playSizeDp: Int,
        val deckMarginDp: Int,
        val topBarPadBottom: Int,
    )

    enum class PlayTreatment { RING, PLAIN, SOLID, GLOW, WHITE }

    fun spec(key: String?): SkinSpec = SkinSpec(
        topBarBackground = com.hikari.app.R.drawable.webui_top_scrim,
        bottomBarBackground = com.hikari.app.R.drawable.webui_bottom_scrim,
        pillBackground = android.R.color.transparent,
        pillTextDp = 12f,
        pillPadH = 10,
        pillPadV = 6,
        pillMargin = 0,
        accentPillRadius = 999f,
        playTreatment = PlayTreatment.GLOW,
        playSizeDp = 76,
        deckMarginDp = 0,
        topBarPadBottom = 6,
    )
}
