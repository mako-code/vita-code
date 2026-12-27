package dev.mako.vita.protocol

// Characters, entities, tags and the direction of text.

internal fun isPunctuation(c: Char): Boolean = c.code < 128 && !c.isLetterOrDigit() && c > ' ' && c.code != 127

internal fun isPunctuation(code: Int): Boolean = when {
    code < 128 -> isPunctuation(code.toChar())
    else -> when (Character.getType(code).toByte()) {
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
        Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION,
        Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL,
        -> true
        else -> false
    }
}

internal fun isCjk(code: Int): Boolean =
    code in 0x1100..0x11FF || code in 0x2E80..0x9FFF || code in 0xA960..0xA97F || code in 0xAC00..0xD7FF || code in 0xF900..0xFAFF || code in 0xFE30..0xFE4F ||
        code in 0xFF00..0xFFEF || code in 0x1B000..0x1B16F || code in 0x20000..0x3FFFF

private val entityPattern = Regex("&(?:#(\\d{1,7})|#[xX]([0-9a-fA-F]{1,6})|([A-Za-z][A-Za-z0-9]{1,31}));")
private val escapePattern = Regex("\\\\([!-/:-@\\[-`{-~])|&(?:#(\\d{1,7})|#[xX]([0-9a-fA-F]{1,6})|([A-Za-z][A-Za-z0-9]{1,31}));")

fun decodeEntities(text: String): String = if ('&' !in text) text else entityPattern.replace(text) { found ->
    decoded(found.value, found.groupValues[1], found.groupValues[2], found.groupValues[3])
}

/** [text] without its backslash escapes and character references. */
internal fun decodeMarkdown(text: String): String = if ('&' !in text && '\\' !in text) text else escapePattern.replace(text) { found ->
    found.groupValues[1].ifEmpty { decoded(found.value, found.groupValues[2], found.groupValues[3], found.groupValues[4]) }
}

private fun decoded(whole: String, decimal: String, hex: String, name: String): String {
    val code = if (decimal.isNotEmpty()) decimal.toInt() else if (hex.isNotEmpty()) hex.toInt(16) else return names[name] ?: names[name.lowercase()]?.takeIf { name.lowercase() in anyCase } ?: whole
    return if (code == 0 || code > 0x10FFFF || code in 0xD800..0xDFFF) "\uFFFD" else String(Character.toChars(code))
}

private val anyCase = setOf("amp", "lt", "gt", "quot", "nbsp", "apos")

private val names: Map<String, String> by lazy {
    val table = "quot:34 amp:38 apos:39 lt:60 gt:62 nbsp:160 iexcl:161 cent:162 pound:163 curren:164 yen:165 brvbar:166 sect:167 uml:168 copy:169 ordf:170 laquo:171 not:172 shy:173 " +
        "reg:174 macr:175 deg:176 plusmn:177 sup2:178 sup3:179 acute:180 micro:181 para:182 middot:183 cedil:184 sup1:185 ordm:186 raquo:187 frac14:188 frac12:189 frac34:190 iquest:191 " +
        "Agrave:192 Aacute:193 Acirc:194 Atilde:195 Auml:196 Aring:197 AElig:198 Ccedil:199 Egrave:200 Eacute:201 Ecirc:202 Euml:203 Igrave:204 Iacute:205 Icirc:206 Iuml:207 ETH:208 " +
        "Ntilde:209 Ograve:210 Oacute:211 Ocirc:212 Otilde:213 Ouml:214 times:215 Oslash:216 Ugrave:217 Uacute:218 Ucirc:219 Uuml:220 Yacute:221 THORN:222 szlig:223 agrave:224 aacute:225 " +
        "acirc:226 atilde:227 auml:228 aring:229 aelig:230 ccedil:231 egrave:232 eacute:233 ecirc:234 euml:235 igrave:236 iacute:237 icirc:238 iuml:239 eth:240 ntilde:241 ograve:242 " +
        "oacute:243 ocirc:244 otilde:245 ouml:246 divide:247 oslash:248 ugrave:249 uacute:250 ucirc:251 uuml:252 yacute:253 thorn:254 yuml:255 OElig:338 oelig:339 Scaron:352 scaron:353 " +
        "Yuml:376 fnof:402 circ:710 tilde:732 Alpha:913 Beta:914 Gamma:915 Delta:916 Epsilon:917 Zeta:918 Eta:919 Theta:920 Iota:921 Kappa:922 Lambda:923 Mu:924 Nu:925 Xi:926 Omicron:927 " +
        "Pi:928 Rho:929 Sigma:931 Tau:932 Upsilon:933 Phi:934 Chi:935 Psi:936 Omega:937 alpha:945 beta:946 gamma:947 delta:948 epsilon:949 zeta:950 eta:951 theta:952 iota:953 kappa:954 " +
        "lambda:955 mu:956 nu:957 xi:958 omicron:959 pi:960 rho:961 sigmaf:962 sigma:963 tau:964 upsilon:965 phi:966 chi:967 psi:968 omega:969 thetasym:977 upsih:978 piv:982 ensp:8194 " +
        "emsp:8195 thinsp:8201 zwnj:8204 zwj:8205 lrm:8206 rlm:8207 ndash:8211 mdash:8212 lsquo:8216 rsquo:8217 sbquo:8218 ldquo:8220 rdquo:8221 bdquo:8222 dagger:8224 Dagger:8225 " +
        "bull:8226 hellip:8230 permil:8240 prime:8242 Prime:8243 lsaquo:8249 rsaquo:8250 oline:8254 frasl:8260 euro:8364 image:8465 weierp:8472 real:8476 trade:8482 alefsym:8501 larr:8592 " +
        "uarr:8593 rarr:8594 darr:8595 harr:8596 crarr:8629 lArr:8656 uArr:8657 rArr:8658 dArr:8659 hArr:8660 forall:8704 part:8706 exist:8707 empty:8709 nabla:8711 isin:8712 notin:8713 " +
        "ni:8715 prod:8719 sum:8721 minus:8722 lowast:8727 radic:8730 prop:8733 infin:8734 ang:8736 and:8743 or:8744 cap:8745 cup:8746 int:8747 there4:8756 sim:8764 cong:8773 asymp:8776 " +
        "ne:8800 equiv:8801 le:8804 ge:8805 sub:8834 sup:8835 nsub:8836 sube:8838 supe:8839 oplus:8853 otimes:8855 perp:8869 sdot:8901 lceil:8968 rceil:8969 lfloor:8970 rfloor:8971 " +
        "lang:9001 rang:9002 loz:9674 spades:9824 clubs:9827 hearts:9829 diams:9830 check:10003 cross:10007 star:9734 starf:9733 phone:9742 female:9792 male:9794 colon:58 comma:44 " +
        "period:46 excl:33 quest:63 num:35 dollar:36 percnt:37 lpar:40 rpar:41 ast:42 plus:43 sol:47 semi:59 equals:61 commat:64 lsqb:91 lbrack:91 bsol:92 rsqb:93 rbrack:93 Hat:94 " +
        "lowbar:95 grave:96 lcub:123 lbrace:123 verbar:124 vert:124 rcub:125 rbrace:125 Tab:9 NewLine:10 hyphen:8208 horbar:8213 rightarrow:8594 leftarrow:8592"
    table.split(' ').associate { it.substringBefore(':') to Character.toChars(it.substringAfter(':').toInt()).concatToString() }
}

private val attributePattern = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")

internal fun htmlAttribute(tag: String, name: String): String? =
    attributePattern.findAll(tag).firstOrNull { it.groupValues[1].equals(name, ignoreCase = true) }
        ?.let { found -> decodeEntities(found.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()) }

private val htmlNames = (
    "a abbr acronym address applet area article aside audio b base bdi bdo big blink blockquote body br button canvas caption center cite code col colgroup data datalist dd del details dfn " +
        "dialog dir div dl dt em embed fieldset figcaption figure font footer form frame frameset g h1 h2 h3 h4 h5 h6 head header hgroup hr html i iframe img input ins kbd label legend li link " +
        "main map mark marquee math menu meta meter nav nobr noframes noscript object ol optgroup option output p param path picture pre progress q rb rp rt rtc ruby s samp script search section " +
        "select small source span strike strong style sub summary sup svg table tbody td template textarea tfoot th thead time title tr track tt u ul var video wbr"
    ).split(' ').toHashSet()

/** Whether [name] is a tag to leave out, and not a type such as `String` or a placeholder such as `name`. */
internal fun isHtmlName(name: String, prefix: Boolean): Boolean {
    if (name.isEmpty()) return prefix
    if (name.length > 1 && name[0].isUpperCase() && name.any { it.isLowerCase() }) return false
    val lower = name.lowercase()
    return lower in htmlNames || prefix && htmlNames.any { it.startsWith(lower) }
}

private val fillIns = (
    "address area audio base body button caption col data embed figure footer form frame head header html iframe image img input label legend link main map menu meta meter nav object option " +
        "output param picture progress script search section select source style table template textarea time title track video"
    ).split(' ').toHashSet()

/**
 * Whether [tag] stands for something to fill in, as in `cp <source> <target>`. Its [name] is a word as well, it has no attributes
 * and shows nothing by itself. Whether its other half follows is up to the caller.
 */
internal fun isFillIn(name: String, tag: String): Boolean =
    name.lowercase() in fillIns && tag.trimStart('<', '/').length <= name.length + 3 && '=' !in tag

/** Takes the tags that [pattern] finds out of [text]. Types and placeholders stay, as in [isHtmlName] and [isFillIn]. */
internal fun withoutTags(text: String, pattern: Regex): String = pattern.replace(text) { found ->
    val name = found.value.trimStart('<', '/').takeWhile { it.isLetterOrDigit() || it == '-' }
    val stays = !isHtmlName(name, prefix = false) || isFillIn(name, found.value) && !text.contains("</$name", ignoreCase = true)
    if (name.isNotEmpty() && stays) found.value else ""
}

enum class TextDirection { Ltr, Rtl }

private fun isRightToLeft(code: Int) =
    code in 0x0590..0x08FF || code in 0xFB1D..0xFDFF || code in 0xFE70..0xFEFC || code in 0x10800..0x10FFF || code in 0x1E800..0x1EFFF

private val sentenceEnd = Regex("(?<=[.!?؟．！？])(?<!\\b[eE][.．][gG][.．])(?<!\\b[iI][.．][eE][.．])[\\s\u200B]+|\\n+")
private val wordEnd = Regex("[\\s\u200B\u2013\u2014]+")

/**
 * The direction most of [text] reads in, or null without letters. Each sentence follows most of its
 * words and the text most of its sentences, so an English name at the start does not turn an Arabic line.
 */
fun textDirection(text: String): TextDirection? {
    var letter = false
    var rightToLeft = false
    for (c in text) {
        if (c.code >= 0x0590 && (isRightToLeft(c.code) || c.isHighSurrogate())) rightToLeft = true
        if (c.isLetter()) letter = true
    }
    if (!rightToLeft) return if (letter) TextDirection.Ltr else null
    return majority(text.split(sentenceEnd).map { sentence -> majority(sentence.split(wordEnd).map(::wordDirection)) { null } }) {
        majority(text.split(wordEnd).map(::wordDirection)) { null }
    }
}

private fun majority(units: List<TextDirection?>, tie: () -> TextDirection?): TextDirection? {
    val rtl = units.count { it == TextDirection.Rtl }
    val ltr = units.count { it == TextDirection.Ltr }
    return if (rtl > ltr) TextDirection.Rtl else if (ltr > rtl) TextDirection.Ltr else tie() ?: units.firstOrNull { it != null }
}

private fun wordDirection(word: String): TextDirection? {
    var at = 0
    while (at < word.length) {
        val code = word.codePointAt(at)
        if (Character.isLetter(code)) return if (isRightToLeft(code)) TextDirection.Rtl else TextDirection.Ltr
        at += Character.charCount(code)
    }
    return null
}
