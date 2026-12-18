package me.rerere.rikkahub.ui.pages.setting.root

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.termux.view.TerminalView
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.pty.RootPtySessionRegistry
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceTerminalViewClient
import me.rerere.rikkahub.ui.theme.ColorMode
import me.rerere.rikkahub.ui.theme.RikkahubTheme
import org.koin.compose.koinInject

@Composable
fun RootTerminalPage() {
    val context = LocalContext.current
    val registry: RootPtySessionRegistry = koinInject()
    val infos by registry.infos.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    var showCloseConfirm by remember { mutableStateOf(false) }
    // 屏幕键盘用的胶水修饰键：点一下亮，敲一个字符自动松开
    var controlDown by remember { mutableStateOf(false) }
    var altDown by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(infos) {
        if (infos.none { it.id == selectedId }) {
            selectedId = infos.firstOrNull()?.id
        }
    }
    val info = infos.firstOrNull { it.id == selectedId } ?: infos.firstOrNull()

    if (info == null) {
        Scaffold { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.root_terminal_empty),
                    style = MaterialTheme.typography.bodyLarge,
                )
                TextButton(onClick = { navController.popBackStack() }) {
                    Text(stringResource(R.string.back))
                }
            }
        }
        return
    }

    val session = registry.session(info.id)
    if (session == null) {
        // Session was closed between collecting info and composing the view.
        Text(
            text = stringResource(R.string.root_terminal_empty),
            modifier = Modifier.padding(24.dp),
        )
        return
    }

    RikkahubTheme(colorMode = ColorMode.DARK) {
        Scaffold { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .background(MaterialTheme.colorScheme.surface),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BackButton()
                    Text(
                        text = "root",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.primaryContainer,
                                RoundedCornerShape(6.dp),
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = if (info.holder == "USER") {
                            stringResource(R.string.root_terminal_holder_user)
                        } else {
                            stringResource(R.string.root_terminal_holder_ai)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    // 按键区只剩 Esc/方向键那两排，清屏和粘贴挪到标题栏
                    TextButton(
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        onClick = {
                            val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val text = clip.primaryClip?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (!text.isNullOrEmpty()) {
                                val bytes = text.toByteArray()
                                session.write(bytes, 0, bytes.size)
                            }
                        },
                    ) { Text(stringResource(R.string.root_terminal_paste)) }
                    TextButton(
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        onClick = {
                            val bytes = "clear\r".toByteArray()
                            session.write(bytes, 0, bytes.size)
                        },
                    ) { Text(stringResource(R.string.root_terminal_clear)) }
                    TextButton(
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        onClick = {
                            if (info.holder == "USER") registry.handBackToAi(info.id)
                            else registry.takeOver(info.id)
                        },
                    ) {
                        Text(
                            if (info.holder == "USER") {
                                stringResource(R.string.root_terminal_hand_back)
                            } else {
                                stringResource(R.string.root_terminal_take_over)
                            }
                        )
                    }
                    TextButton(
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        onClick = { showCloseConfirm = true },
                    ) {
                        Text(stringResource(R.string.root_terminal_end))
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    infos.forEach { item ->
                        val selected = item.id == info.id
                        Row(
                            modifier = Modifier
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    RoundedCornerShape(50),
                                )
                                .clickable { selectedId = item.id }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(6.dp)
                                    .background(
                                        if (item.running) Color(0xFF4CAF50)
                                        else MaterialTheme.colorScheme.error,
                                        RoundedCornerShape(50),
                                    ),
                            )
                            Text(
                                text = item.id,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            if (item.holder == "USER") {
                                Text(
                                    text = "接管",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                            if (item.hasUnread) {
                                Box(
                                    Modifier
                                        .size(6.dp)
                                        .background(Color(0xFFE53935), RoundedCornerShape(50)),
                                )
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    RootTerminalView(
                        session = session,
                        sessionId = info.id,
                        controlDown = controlDown,
                        altDown = altDown,
                        onModifierConsumed = {
                            controlDown = false
                            altDown = false
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                RootTerminalKeyBar(
                    controlDown = controlDown,
                    altDown = altDown,
                    onControlToggle = {
                        controlDown = !controlDown
                        if (controlDown) altDown = false
                    },
                    onAltToggle = {
                        altDown = !altDown
                        if (altDown) controlDown = false
                    },
                    onModifierConsumed = {
                        controlDown = false
                        altDown = false
                    },
                    onSend = { text ->
                        val bytes = text.toByteArray()
                        session.write(bytes, 0, bytes.size)
                    },
                )
            }
        }
    }

    if (showCloseConfirm) {
        AlertDialog(
            onDismissRequest = { showCloseConfirm = false },
            title = { Text(stringResource(R.string.root_terminal_end_title)) },
            text = { Text(stringResource(R.string.root_terminal_end_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCloseConfirm = false
                        scope.launch {
                            runCatching { registry.close(info.id) }
                            if (registry.infos.value.isEmpty()) navController.popBackStack()
                        }
                    },
                ) { Text(stringResource(R.string.root_terminal_end)) }
            },
            dismissButton = {
                TextButton(onClick = { showCloseConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun RootTerminalView(
    session: com.termux.terminal.TerminalSession,
    sessionId: String,
    controlDown: Boolean,
    altDown: Boolean,
    onModifierConsumed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val registry: RootPtySessionRegistry = koinInject()
    val terminalTextSizePx = with(LocalDensity.current) { 12.sp.roundToPx() }
    val terminalTypeface = remember(context) {
        ResourcesCompat.getFont(context, R.font.jetbrains_mono) ?: Typeface.MONOSPACE
    }
    val viewClient = remember(sessionId) { WorkspaceTerminalViewClient(context) }
    viewClient.controlDown = controlDown
    viewClient.altDown = altDown
    viewClient.onModifierConsumed = onModifierConsumed

    DisposableEffect(sessionId) {
        onDispose {
            viewClient.terminalView = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            TerminalView(viewContext, null).apply {
                isFocusable = true
                isFocusableInTouchMode = true
                setTextSize(terminalTextSizePx)
                setTypeface(terminalTypeface)
                setTerminalViewClient(viewClient)
                attachSession(session)
                registry.attachView(sessionId, this)
                viewClient.terminalView = this
                post { viewClient.focusAndShowKeyboard() }
            }
        },
        update = { view ->
            view.isFocusable = true
            view.isFocusableInTouchMode = true
            view.setTextSize(terminalTextSizePx)
            view.setTypeface(terminalTypeface)
            view.setTerminalViewClient(viewClient)
            view.attachSession(session)
            registry.attachView(sessionId, view)
            viewClient.terminalView = view
            view.onScreenUpdated()
        },
    )
}

/**
 * 底部两排按键（跟图里一样：Esc / - Home ↑ End PgUp；Tab Ctrl Alt ← ↓ → PgDn）。
 * Ctrl / Alt 是粘滞修饰键：点一下亮起，用屏幕键盘敲的下一字符自动带上（Ctrl+C 就是点 Ctrl 再敲 c），
 * 敲完自动松开；方向键在 Ctrl 亮着时发 Ctrl-方向键。
 */
@Composable
private fun RootTerminalKeyBar(
    controlDown: Boolean,
    altDown: Boolean,
    onControlToggle: () -> Unit,
    onAltToggle: () -> Unit,
    onModifierConsumed: () -> Unit,
    onSend: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RootKey("Esc", Modifier.weight(1f)) { onSend("\u001B") }
            RootKey("/", Modifier.weight(1f)) { onSend("/") }
            RootKey("-", Modifier.weight(1f)) { onSend("-") }
            RootKey("Home", Modifier.weight(1f)) { onSend("\u001B[H") }
            RootKey("↑", Modifier.weight(1f)) {
                onSend(if (controlDown) "\u001B[1;5A" else "\u001B[A")
                if (controlDown || altDown) onModifierConsumed()
            }
            RootKey("End", Modifier.weight(1f)) { onSend("\u001B[F") }
            RootKey("PgUp", Modifier.weight(1f)) { onSend("\u001B[5~") }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RootKey("Tab", Modifier.weight(1f)) { onSend("\t") }
            RootKey("Ctrl", Modifier.weight(1f), selected = controlDown, onClick = onControlToggle)
            RootKey("Alt", Modifier.weight(1f), selected = altDown, onClick = onAltToggle)
            RootKey("←", Modifier.weight(1f)) {
                onSend(if (controlDown) "\u001B[1;5D" else "\u001B[D")
                if (controlDown || altDown) onModifierConsumed()
            }
            RootKey("↓", Modifier.weight(1f)) {
                onSend(if (controlDown) "\u001B[1;5B" else "\u001B[B")
                if (controlDown || altDown) onModifierConsumed()
            }
            RootKey("→", Modifier.weight(1f)) {
                onSend(if (controlDown) "\u001B[1;5C" else "\u001B[C")
                if (controlDown || altDown) onModifierConsumed()
            }
            RootKey("PgDn", Modifier.weight(1f)) { onSend("\u001B[6~") }
        }
    }
}

@Composable
private fun RootKey(
    label: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(40.dp)
            .background(
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                },
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = FontFamily.Monospace,
            ),
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
        )
    }
}
