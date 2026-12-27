package dev.mako.vita.code.data

import android.os.Build
import dev.mako.vita.protocol.ClientIdentity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * What a triage tells the agent about this app and phone. It is sent only when the user asks for a triage, and it is
 * the only request that names the phone's model or its Android version.
 */
fun ClientIdentity.forTriage(): JsonObject = buildJsonObject {
    putJsonObject("client") {
        put("label", label)
        put("deviceType", if (tablet) "tablet" else "mobile")
        put("os", "Android")
        put("osMajorVersion", Build.VERSION.RELEASE.substringBefore('.').toIntOrNull() ?: Build.VERSION.SDK_INT)
        put("deviceModel", Build.MODEL)
        put("surface", "mobile")
        put("appVersion", appVersion)
    }
}
