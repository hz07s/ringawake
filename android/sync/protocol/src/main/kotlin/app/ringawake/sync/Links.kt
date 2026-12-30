package app.ringawake.sync

/** What is shown, scanned, pasted or typed to link two people or to open an account (contract/vectors/links.json, D61). */
object Links {
    enum class Kind { FRIEND, LOGIN }

    /** [secret] is what goes to the server, never the whole link. */
    data class Found(val kind: Kind, val secret: String)

    private val SECRET = Regex("""(?:^|#)([fd]_[A-Za-z0-9_-]{22})$""")
    private val CODE = Regex("[0-9A-HJKMNP-TV-Z]{8}")

    /** Null: it is neither an invitation nor a code. The host of a link decides nothing: the app always talks to its own server. */
    fun read(text: String): Found? {
        val clean = text.trim()
        SECRET.find(clean)?.let {
            val secret = it.groupValues[1]
            return Found(if (secret.startsWith("d_")) Kind.LOGIN else Kind.FRIEND, secret)
        }
        val code = clean.uppercase(java.util.Locale.ROOT).filterNot { it.isWhitespace() || it == '-' || it == '_' }.replace('O', '0').replace('I', '1').replace('L', '1')
        return if (CODE.matches(code)) Found(Kind.FRIEND, "${code.take(4)}-${code.drop(4)}") else null
    }

    /** What is shared, and also what the QR of an invitation has. [web]: `https://ringawake.example`. */
    fun invitation(web: String, secret: String) = "${web.trimEnd('/')}/i#$secret"
}
