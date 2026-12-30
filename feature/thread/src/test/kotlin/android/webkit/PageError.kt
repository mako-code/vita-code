package android.webkit

/** Why a page did not load. Only Android's own package may make one. */
class PageError(private val words: String) : WebResourceError() {
    override fun getErrorCode() = WebViewClient.ERROR_CONNECT
    override fun getDescription(): CharSequence = words
}
