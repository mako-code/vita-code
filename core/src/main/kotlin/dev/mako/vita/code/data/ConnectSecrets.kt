package dev.mako.vita.code.data

private val address = Regex("(?i)\\b(?:https?|wss?|vitacode)://\\S+")
private val secret = Regex("(?i)\\b(bearer|dpop|token|ticket|credential|code)([=: ]+)[A-Za-z0-9._~+/-]{8,}")
private val signed = Regex("\\beyJ[A-Za-z0-9._-]{16,}")
private val host = Regex("(?i)(?:[\\w-]+(?:\\.[\\w-]+)*/)?(?:\\d{1,3}(?:\\.\\d{1,3}){3}|\\[[\\da-f:.%]*:[\\da-f:.%\\w]*])(?::\\d+)?|(?<=host \")[^\"]+|\\b(?![\\w.-]+\\.(?:kt|java):)[\\w-]+(?:\\.[\\w-]+)+:\\d{2,5}\\b")
private val email = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")

/** Messages of network errors can hold addresses and tokens. Neither helps to find a bug, so both go before one is kept. */
fun withoutSecrets(text: String): String = text.replace(address, "<address>").replace(secret, "$1$2<hidden>").replace(signed, "<hidden>").replace(email, "<email>").replace(host, "<address>")
