package dev.mako.vita.code.review.code

import dev.mako.vita.protocol.review.DiffFile
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.LineCounts
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.PathText
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Suggestions
import dev.mako.vita.code.review.Tick
import dev.mako.vita.code.review.WritingField
import dev.mako.vita.code.review.pull.FileTitle
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.OnScreenKey
import dev.mako.vita.code.ui.ScreenKey
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.Copying
import dev.mako.vita.code.ui.menu.FileActs
import dev.mako.vita.code.ui.menu.FileUndoing
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.LocalOrigin
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.fileMenu
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import kotlinx.coroutines.delay

/** A screen that belongs to code: one slim line on top, out of which its menus grow, and the code. What can be done is in the bar. */
@Composable
fun CodePage(
    title: String,
    detail: String?,
    onBack: () -> Unit,
    onTitle: ((Origin) -> Unit)? = null,
    menu: (() -> Menu)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    backIcon: String = Icons.Back,
    backLabel: String = say(R.string.review_back),
    /** Looks for words on this page. Its bar takes the place of the line on top, and the key for it leads here. */
    find: PageFind? = null,
    findLabel: String = "",
    /** What the search can't know of, said below its bar. */
    findLeft: String? = null,
    /** Says what the code belongs to, and stays while it is read. */
    place: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val menus = LocalMenus.current
    val ground = rememberOrigin(26.dp, 12.dp)
    // A page beneath another one is still there, and nobody sees it.
    if (find != null) OnScreenKey(ScreenKey.Find, enabled = LocalOnTop.current) { find.start() }
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        if (find?.open == true) PageFindBar(find, findLabel, findLeft) else CompositionLocalProvider(LocalOrigin provides ground) {
            Row(Modifier.fillMaxWidth().menuOrigin(ground).padding(start = 4.dp, end = 4.dp, top = 4.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(backIcon, backLabel, onClick = onBack)
                Column(Modifier.weight(1f).then(if (onTitle != null) Modifier.touchRow(inset = 0.dp) { onTitle(ground) } else Modifier).padding(vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        PathText(title, Modifier.weight(1f, fill = false).menuPart(OriginPart.Title), Vita.type.row.copy(fontWeight = FontWeight(600)), Vita.colors.ink)
                        if (onTitle != null) Icon(Icons.Chevron, size = 16.dp, color = Vita.colors.faint)
                    }
                    if (detail != null) PathText(detail, Modifier.menuPart(OriginPart.Detail))
                }
                actions()
                if (menu != null) IconButton(Icons.More, say(R.string.review_more)) { menus.open(menu(), ground) }
            }
        }
        place?.invoke()
        Box(Modifier.weight(1f)) { content() }
    }
}

/** Long lines wrapped or not, beside the search. It is filled while they are. */
@Composable
internal fun WrapButton(on: Boolean, onChange: (Boolean) -> Unit) {
    val colors = Vita.colors
    IconButton(
        Icons.Wrap, say(R.string.review_wrap_lines), Modifier.semantics { stateDescription = say(if (on) R.string.review_ticked else R.string.review_unticked) },
        fill = if (on) colors.ink else Color.Transparent, tint = if (on) colors.ground else colors.ink,
    ) { onChange(!on) }
}

/** Stays at the top while its file is being read. Touching it folds the file. */
@Composable
fun FileHead(section: CodeSection, folded: Boolean, done: Boolean, onFold: () -> Unit, /** It was read, and has changed since. */ changed: Boolean = false, undo: ((DiffFile) -> FileUndoing)? = null, onTick: ((Boolean) -> Unit)?) {
    val file = section.file
    val menus = LocalMenus.current
    val origin = rememberOrigin(18.dp, 12.dp)
    val context = LocalContext.current
    val turn by animateFloatAsState(if (folded) -90f else 0f, Springs.spatial(), label = "fold")
    Row(
        Modifier.fillMaxWidth().background(Vita.colors.ground).touchRow(label = if (folded) say(R.string.review_unfold) else say(R.string.review_fold), onLongPress = {
            // The bar cuts long paths in the middle. Here is all of it.
            menus.open(
                fileMenu(
                    MenuHead(file.path.substringAfterLast('/'), file.path, aside = { LineCounts(file.additions, file.deletions) }),
                    FileActs(read = done, onRead = onTick, copies = listOf(Copying.path(file.path) { Links.copy(context, file.path) }), undo = undo?.invoke(file)),
                ),
                origin,
            )
        }, onClick = onFold).menuOrigin(origin).heightIn(min = 60.dp).padding(start = 24.dp, end = if (onTick != null) 5.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { stateDescription = if (folded) say(R.string.review_folded) else say(R.string.review_expanded) }.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            FileTitle(file, done)
            if (changed) ChangedSince()
        }
        Icon(Icons.Chevron, Modifier.padding(start = 12.dp).graphicsLayer { rotationZ = turn }, 17.dp, Vita.colors.faint)
        if (onTick != null) Row(Modifier.press { onTick(!done) }.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(say(R.string.review_read), Vita.type.tiny, Modifier.clearAndSetSemantics { }, color = if (done) Vita.colors.muted else Vita.colors.faint)
            Tick(done, say(R.string.review_read_file, file.path), onChange = onTick)
        }
    }
}

/** Stands with a file that has to be read once more. */
@Composable
internal fun ChangedSince() = Text(say(R.string.review_changed_since), Vita.type.small, color = Vita.colors.teal, maxLines = 1)

/** Something said about a line, on a card right under it. */
@Composable
fun NoteCard(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).widthIn(max = 640.dp).background(Vita.colors.raised, Shapes.card)
            .then(if (onClick != null) Modifier.touchRow(inset = 0.dp, onClick = onClick) else Modifier).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp), content = content,
    )
}

/** The field that opens under a touched line. It is brought above the keyboard once that is up. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun NoteEditor(
    text: String,
    onChange: (String) -> Unit,
    label: String,
    save: String,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    suggestions: Suggestions? = null,
    maySave: Boolean = text.isNotBlank(),
    other: String? = null,
    onOther: () -> Unit = {},
    above: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) {
        // The keyboard takes a moment, and only then is it known how much room is left.
        repeat(3) {
            delay(140)
            view.bringIntoView()
        }
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(view).padding(horizontal = 12.dp, vertical = 6.dp).widthIn(max = 640.dp).background(Vita.colors.raised, Shapes.card).padding(vertical = 6.dp)) {
        above?.invoke(this)
        WritingField(text, onChange, label, suggestions = suggestions, maxLines = 8, fill = Vita.colors.raised, focused = true)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, itemVerticalAlignment = Alignment.CenterVertically) {
            QuietAction(say(R.string.review_cancel), color = Vita.colors.muted, onClick = onCancel)
            Spacer(Modifier.weight(1f))
            if (other != null) QuietAction(other, color = Vita.colors.muted, onClick = onOther)
            QuietAction(save, enabled = maySave, onClick = onSave)
        }
    }
}
