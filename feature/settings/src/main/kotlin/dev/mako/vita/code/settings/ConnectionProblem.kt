package dev.mako.vita.code.settings

/** Why a test of a service failed. The words of the service itself can hold a key or a private address, so they are only sorted and never shown. */
internal enum class ConnectionProblem(val text: Int) {
    Key(R.string.setup_reason_key), Address(R.string.setup_reason_address), Certificate(R.string.setup_reason_certificate),
    Slow(R.string.setup_reason_slow), Unreachable(R.string.setup_reason_unreachable), Unknown(R.string.setup_reason_unknown);

    companion object {
        private val signs = listOf(
            Certificate to Regex("certificate|self.signed|\\btls\\b|\\bssl\\b", RegexOption.IGNORE_CASE),
            Key to Regex("\\b40[13]\\b|unauthori[sz]ed|forbidden|invalid.{0,12}key|authentication", RegexOption.IGNORE_CASE),
            Address to Regex("\\b40[45]\\b|not found|invalid url", RegexOption.IGNORE_CASE),
            Slow to Regex("time[d-]?.?out|etimedout", RegexOption.IGNORE_CASE),
            Unreachable to Regex("enotfound|econn|ehostunreach|enetunreach|getaddrinfo|fetch failed|network|refused|unreachable", RegexOption.IGNORE_CASE),
        )

        fun of(message: String?): ConnectionProblem = message?.let { said -> signs.firstOrNull { it.second.containsMatchIn(said) }?.first } ?: Unknown
    }
}
