package com.niimbot.printagent.util

/**
 * The language chosen in Settings, readable from plain Kotlin code (POS client, form rules) that has
 * no Android context. Android screens get the same language through their resources instead.
 */
object AppLanguage {
    const val INDONESIAN = "id"
    const val ENGLISH = "en"
    val SUPPORTED = listOf(INDONESIAN, ENGLISH)

    @Volatile
    var code: String = INDONESIAN
        set(value) {
            field = if (value in SUPPORTED) value else INDONESIAN
        }

    val isEnglish: Boolean get() = code == ENGLISH

    /** Picks the Indonesian or English wording of a message built in code. */
    fun text(indonesian: String, english: String): String = if (isEnglish) english else indonesian
}
