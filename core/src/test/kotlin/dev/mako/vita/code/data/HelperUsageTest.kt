package dev.mako.vita.code.data

import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.RunAttempt
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TokenCounts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HelperUsageTest {
    @Test fun reusedThreadCountsOnlyCurrentAttempt() {
        fun turn(id: String) = Json.parseToJsonElement("""{"runAttemptId":"$id","model":"actual","turnTokenUsage":{"inputTokens":100,"cachedInputTokens":30,"cacheCreationTokens":10,"outputTokens":12,"reasoningTokens":8}}""").jsonObject
        val state = ThreadState(
            runs = listOf(Run("a", 1, "completed", requestedAt = 1), Run("b", 2, "completed", requestedAt = 2)),
            attempts = listOf(RunAttempt("1", "a", status = "completed"), RunAttempt("2", "b", status = "completed")),
            providerTurns = listOf(turn("1"), turn("2")),
        )
        assertEquals(HelperUsage("mac", "actual", TokenCounts(60, 30, 10, 12), false), state.helperUsage("mac", "requested", setOf("a")))
        assertNull(state.helperUsage("mac", "requested", setOf("a", "b")))
    }

    @Test fun aggregatesWithoutConvertingMissingDataToZero() {
        val feature = SmartFeature.Polish
        val use = HelperUsage("mac", "model", TokenCounts(5, outputTokens = 2), true)
        val legacy = Json.decodeFromString<HelpUses>("""{"counts":{"100/${feature.key}":1}}""")
        val uses = legacy.plus(feature, 101, use).plus(feature, 101, use).plus(feature, 101, use.copy(estimated = false))
        assertEquals(4, uses.recent(106).single().second)
        assertEquals(2, uses.details(106, feature).size)
        assertEquals(14L, uses.details(106, feature).single { it.estimated }.tokens.total)
        assertEquals(emptyMap<String, List<HelperUsage>>(), uses.plus(feature, 108).usage)
        assertEquals(2L, textTokens("😀a"))
    }
}
