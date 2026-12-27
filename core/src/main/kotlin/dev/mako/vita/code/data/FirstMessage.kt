package dev.mako.vita.code.data

import java.util.UUID

/**
 * The id of the message that starts the thread [threadId]. A thread that never began left nothing but its id, and by this
 * its page finds the draft the message went back to, also after the app was ended in between.
 */
fun firstMessageId(threadId: String): String = UUID.nameUUIDFromBytes("first message of $threadId".toByteArray()).toString()
