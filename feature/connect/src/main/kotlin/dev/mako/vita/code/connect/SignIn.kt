package dev.mako.vita.code.connect

import androidx.compose.ui.platform.LocalResources
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Connect
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.SignInStep
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val ResendAfterMs = 30_000L

/** Email, then the code from the mail. Once the account answers, the screen around this takes over. */
@Composable
internal fun SignIn(connect: Connect, onBack: (() -> Unit)?) {
    var email by rememberSaveable { mutableStateOf("") }
    var step by remember { mutableStateOf<SignInStep?>(null) }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<IOException?>(null) }
    val text = LocalResources.current
    // Said when shown, so it follows a change of language.
    val problem = trouble?.let { signInProblem(it, text) }
    var refusal by remember { mutableIntStateOf(0) }
    var sentAt by remember { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        trouble = null
        scope.launch {
            try {
                block()
            } catch (error: IOException) {
                trouble = error
                if (error.wrongCode) refusal++ else Haptics.reject(view)
            } finally {
                busy = false
            }
        }
    }
    fun goBack() {
        trouble = null
        step = null
    }
    BackHandler(enabled = step != null && !busy) { goBack() }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        Box(Modifier.heightIn(min = 60.dp).padding(start = 6.dp, top = 4.dp), contentAlignment = Alignment.CenterStart) {
            val back = if (step != null) ({ goBack() }) else onBack
            if (back != null) IconButton(Icons.Back, text.getString(R.string.connect_back), onClick = back)
        }
        AnimatedContent(
            step, Modifier.weight(1f).fillMaxWidth(), contentKey = { it?.javaClass },
            transitionSpec = {
                val side = if (targetState == null) -1 else 1
                (slideInHorizontally(Springs.spatial()) { side * it / 8 } + fadeIn(Springs.settle())) togetherWith
                    (slideOutHorizontally(Springs.spatial()) { -side * it / 8 } + fadeOut(Springs.quick()))
            },
            label = "sign in",
        ) { shown ->
            when (shown) {
                is SignInStep.EmailCode -> CodeStep(
                    title = text.getString(R.string.connect_check_email), message = text.getString(R.string.connect_code_sent, shown.email), label = text.getString(R.string.connect_six_digits),
                    busy = busy, problem = problem, refusal = refusal, since = sentAt,
                    onCode = { code -> run { step = connect.confirm(shown, code).also { Haptics.commit(view) } } },
                ) {
                    Resend(sentAt, busy) { run { connect.resend(shown); sentAt = System.currentTimeMillis() } }
                }
                is SignInStep.SecondFactor -> SecondStep(shown, busy, problem, refusal) { code, backup ->
                    run { step = connect.confirm(shown, code, backup).also { Haptics.commit(view) } }
                }
                else -> EmailStep(email, { email = it; trouble = null }, busy, problem) {
                    run {
                        val asked = System.currentTimeMillis()
                        step = connect.begin(email)
                        sentAt = asked
                    }
                }
            }
        }
    }
}

@Composable
private fun Step(title: String, message: String, problem: String?, body: @Composable () -> Unit, footer: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        // Leave room for the field even when the keyboard and two actions would take the whole page.
        var footerHeight by remember { mutableIntStateOf(0) }
        val compact = constraints.maxHeight - footerHeight < with(LocalDensity.current) { 60.dp.roundToPx() }
        val scroll = rememberScrollState()
        val page = if (compact) Modifier.verticalScroll(scroll) else Modifier
        Column(Modifier.fillMaxSize().then(page), horizontalAlignment = Alignment.CenterHorizontally) {
            val words = if (compact) Modifier else Modifier.weight(1f).verticalScroll(scroll)
            Column(words.widthIn(max = 480.dp).fillMaxWidth()) {
                Spacer(Modifier.size(12.dp))
                Text(title, Vita.type.headline)
                Text(message, Vita.type.body, Modifier.padding(top = 8.dp, bottom = 32.dp), color = Vita.colors.muted)
                body()
                AnimatedVisibility(problem != null) {
                    Text(problem.orEmpty(), Vita.type.small, Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.rose)
                }
            }
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().onSizeChanged { footerHeight = it.height }.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) { footer() }
        }
    }
}

@Composable
internal fun EmailStep(email: String, onEmail: (String) -> Unit, busy: Boolean, problem: String?, onNext: () -> Unit) {
    val focus = remember { FocusRequester() }
    val large = LocalDensity.current.fontScale > 1.5f
    val text = LocalResources.current
    LaunchedEffect(Unit) { if (!large) focus.requestFocus() }
    Step(
        text.getString(R.string.connect_sign_in), text.getString(R.string.connect_sign_in_about), problem,
        body = {
            TextBox(
                email, onEmail, text.getString(R.string.connect_email), Modifier.focusRequester(focus).semantics { contentType = ContentType.EmailAddress },
                keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                fill = Vita.colors.raised, onDone = { if (!busy && looksLikeEmail(email)) onNext() },
            )
        },
    ) {
        Button(if (busy) text.getString(R.string.connect_sending_code) else text.getString(R.string.connect_continue), Modifier.fillMaxWidth(), enabled = !busy && looksLikeEmail(email), onClick = onNext)
    }
}

@Composable
internal fun CodeStep(
    title: String, message: String, label: String, busy: Boolean, problem: String?, refusal: Int, since: Long,
    onCode: (String) -> Unit, footer: @Composable () -> Unit,
) {
    var code by remember { mutableStateOf("") }
    val text = LocalResources.current
    LaunchedEffect(refusal) { if (refusal > 0) code = "" }
    Step(title, message, problem, body = {
        CodeCells(
            code,
            { next ->
                val finished = next.length == CodeLength && next != code
                code = next
                if (finished) onCode(next)
            },
            label, !busy, refusal, problem, since,
        )
    }) {
        // A lost connection keeps the digits, so the same code can be sent again.
        if (problem != null && !busy && code.length == CodeLength) Button(text.getString(R.string.connect_try_again), Modifier.fillMaxWidth()) { onCode(code) }
        footer()
    }
}

@Composable
internal fun Resend(sentAt: Long, busy: Boolean, onResend: () -> Unit) {
    var left by remember { mutableLongStateOf(ResendAfterMs) }
    LaunchedEffect(sentAt) {
        while (true) {
            left = (sentAt + ResendAfterMs - System.currentTimeMillis()).coerceAtLeast(0)
            if (left == 0L) break
            delay(200)
        }
    }
    val waiting = left > 0 || busy
    val text = LocalResources.current
    Row(
        Modifier.press(!waiting, onClick = onResend).heightIn(min = 48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (left > 0) text.getString(R.string.connect_new_code_in, (left + 999) / 1000) else text.getString(R.string.connect_new_code),
            Vita.type.label.copy(fontFeatureSettings = "tnum"), color = if (waiting) Vita.colors.faint else Vita.colors.ink,
        )
    }
}

@Composable
private fun SecondStep(step: SignInStep.SecondFactor, busy: Boolean, problem: String?, refusal: Int, onCode: (String, backup: Boolean) -> Unit) {
    var backup by remember { mutableStateOf(false) }
    var word by remember { mutableStateOf("") }
    val text = LocalResources.current
    if (!backup) {
        CodeStep(text.getString(R.string.connect_one_more_code), text.getString(R.string.connect_one_more_code_about), text.getString(R.string.connect_six_digits), busy, problem, refusal, Long.MAX_VALUE, { onCode(it, false) }) {
            if (step.backupCodes) Button(text.getString(R.string.connect_use_backup), Modifier.fillMaxWidth(), tone = Tone.Quiet, enabled = !busy) { backup = true }
        }
    } else {
        Step(text.getString(R.string.connect_backup_code), text.getString(R.string.connect_backup_about), problem, body = {
            TextBox(word, { word = it }, text.getString(R.string.connect_backup_code), fill = Vita.colors.raised, keyboard = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done), onDone = { if (!busy && word.isNotBlank()) onCode(word.trim(), true) })
        }) {
            Button(if (busy) text.getString(R.string.connect_checking_code) else text.getString(R.string.connect_continue), Modifier.fillMaxWidth(), enabled = !busy && word.isNotBlank()) { onCode(word.trim(), true) }
            Button(text.getString(R.string.connect_use_authenticator), Modifier.fillMaxWidth(), tone = Tone.Quiet, enabled = !busy) { backup = false }
        }
    }
}
