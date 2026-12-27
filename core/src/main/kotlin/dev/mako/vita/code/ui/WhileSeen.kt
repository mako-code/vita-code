package dev.mako.vita.code.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineScope

/**
 * As `LaunchedEffect`, but it stops while the app is out of sight or the screen is off, and begins anew after that.
 * For whatever goes on by the clock: Compose holds only its frames back then, and composes everything else as before.
 */
@Composable
fun WhileSeen(vararg keys: Any?, block: suspend CoroutineScope.() -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, *keys) { owner.repeatOnLifecycle(Lifecycle.State.STARTED, block) }
}

/**
 * What a running clock shows next. A computer tells its time only once it answers. If it is a little behind the phone,
 * the clock waits for it instead of going back.
 */
fun onward(shown: Long, now: Long): Long = if (now < shown && shown - now < 5_000) shown else now
