package io.github.jqssun.airplay.service

/** A new sender waits until the user allows or refuses it. [name] is empty if the sender gave none. */
data class SenderQuestion(val id: Int, val name: String, val address: String)

private const val NAME_LENGTH = 40
private val SPACES = Regex("[\\p{Cc}\\p{Z}]+")
// also the marks that turn the direction of the text, and halves of characters
private val INVISIBLE = Regex("\\p{C}")
// piles of accents cover the lines above and below
private val ACCENTS = Regex("(\\p{M}{2})\\p{M}+")

/** The name of an unknown device can be any bytes: one short line without tricks remains. */
fun senderName(bytes: ByteArray): String {
    val name = bytes.decodeToString().replace(SPACES, " ").replace(INVISIBLE, "").replace(ACCENTS, "$1").trim()
    if (name.codePointCount(0, name.length) <= NAME_LENGTH) return name
    return name.substring(0, name.offsetByCodePoints(0, NAME_LENGTH - 1)).trimEnd() + "…"
}
