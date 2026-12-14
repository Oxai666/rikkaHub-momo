package me.rerere.rikkahub.ui.pages.setting

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Play
import me.rerere.hugeicons.stroke.Stop
import me.rerere.hugeicons.stroke.View
import me.rerere.hugeicons.stroke.ViewOff
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.service.WebServerService
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.nav.OneUITopAppBar
import me.rerere.rikkahub.ui.components.ui.SettingGroupIcon
import me.rerere.rikkahub.ui.components.ui.SettingGroupInputItem
import me.rerere.rikkahub.ui.components.ui.SettingGroupItem
import me.rerere.rikkahub.ui.components.ui.SettingsGroup
import me.rerere.rikkahub.ui.components.ui.permission.PermissionLocalNetwork
import me.rerere.rikkahub.ui.components.ui.permission.PermissionManager
import me.rerere.rikkahub.ui.components.ui.permission.PermissionNotification
import me.rerere.rikkahub.ui.components.ui.permission.rememberPermissionState
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.utils.plus
import me.rerere.rikkahub.web.WebServerManager
import org.koin.compose.koinInject

@Composable
fun SettingWebPage() {
    val webServerManager: WebServerManager = koinInject()
    val settingsStore: SettingsStore = koinInject()
    val settings = LocalSettings.current
    val serverState by webServerManager.state.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val toaster = LocalToaster.current
    val copiedText = stringResource(R.string.copied)
    var portText by remember(settings.webServerPort) {
        mutableStateOf(settings.webServerPort.toString())
    }
    var accessPasswordText by remember(settings.webServerAccessPassword) {
        mutableStateOf(settings.webServerAccessPassword)
    }
    var passwordVisible by remember { mutableStateOf(false) }

    val permissionState = rememberPermissionState(
        permissions = buildSet {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(PermissionNotification)
            }
            if (Build.VERSION.SDK_INT >= 37 && !settings.webServerLocalhostOnly) {
                add(PermissionLocalNetwork)
            }
        },
    )
    PermissionManager(permissionState = permissionState)

    var pendingStart by remember { mutableStateOf(false) }

    fun startWebServer() {
        val intent = Intent(context, WebServerService::class.java).apply {
            action = WebServerService.ACTION_START
            putExtra(WebServerService.EXTRA_PORT, settings.webServerPort)
            putExtra(WebServerService.EXTRA_LOCALHOST_ONLY, settings.webServerLocalhostOnly)
        }
        context.startForegroundService(intent)
        scope.launch {
            settingsStore.update { it.copy(webServerEnabled = true) }
        }
    }

    LaunchedEffect(permissionState.allPermissionsGranted) {
        if (pendingStart && permissionState.allPermissionsGranted) {
            pendingStart = false
            startWebServer()
        }
    }

    fun copyUrl(url: String) {
        clipboardManager.setText(AnnotatedString(url))
        toaster.show(copiedText)
    }

    Scaffold(
        topBar = {
            OneUITopAppBar(
                title = "网络访问",
                scrollBehavior = scrollBehavior,
                navigationIcon = { BackButton() },
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item("hero") {
                val settingsSurface = if (LocalDarkMode.current) {
                    MaterialTheme.colorScheme.surfaceContainerLow
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(28.dp),
                    color = settingsSurface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to MaterialTheme.colorScheme.primaryContainer,
                                        0.35f to MaterialTheme.colorScheme.primaryContainer,
                                        1.0f to settingsSurface,
                                    )
                                )
                            )
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "浏览器中的 ${stringResource(R.string.app_name)}",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = if (serverState.isRunning) "服务器运行中" else "服务器离线",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.86f),
                        )
                        Text(
                            text = "启动本地 Web 服务器以浏览对话并从同一网络上的设备发送消息。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                if (serverState.isLoading) return@Button
                                if (!serverState.isRunning) {
                                    if (permissionState.allPermissionsGranted) {
                                        startWebServer()
                                    } else {
                                        pendingStart = true
                                        permissionState.requestPermissions()
                                    }
                                } else {
                                    val intent = Intent(context, WebServerService::class.java).apply {
                                        action = WebServerService.ACTION_STOP
                                    }
                                    context.startService(intent)
                                    scope.launch {
                                        settingsStore.update { it.copy(webServerEnabled = false) }
                                    }
                                }
                            },
                            // 没设访问密码不许启动：不鉴权的 web 服务等于把会话历史挂到局域网上
                            enabled = serverState.isRunning || settings.webServerAccessPassword.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp),
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            if (serverState.isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 3.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(8.dp))
                            } else {
                                Icon(
                                    imageVector = if (serverState.isRunning) HugeIcons.Stop else HugeIcons.Play,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                text = if (serverState.isRunning) {
                                    stringResource(R.string.setting_page_web_server_stop)
                                } else {
                                    stringResource(R.string.setting_page_web_server_start)
                                },
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        if (!serverState.isRunning && settings.webServerAccessPassword.isBlank()) {
                            Text(
                                text = "先在下方「访问」里设置访问密码——没有密码服务器不会启动（开了就是把会话和设置挂在局域网上）。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            item("access") {
                SettingsGroup(title = "访问") {
                    SettingGroupInputItem(
                        title = stringResource(R.string.setting_page_web_server_port),
                        subtitle = stringResource(R.string.setting_page_web_server_port_desc),
                        icon = { SettingGroupIcon(Icons.Rounded.Public) },
                    ) {
                        OutlinedTextField(
                            value = portText,
                            onValueChange = { value ->
                                portText = value.filter { it.isDigit() }
                                val port = portText.toIntOrNull()
                                if (port != null && port in 1024..65535) {
                                    scope.launch {
                                        settingsStore.update { it.copy(webServerPort = port) }
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            isError = portText.toIntOrNull()?.let { it !in 1024..65535 } ?: true,
                            enabled = !serverState.isRunning,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    SettingGroupItem(
                        title = stringResource(R.string.setting_page_web_server_localhost_only),
                        subtitle = stringResource(R.string.setting_page_web_server_localhost_only_desc),
                        icon = { SettingGroupIcon(Icons.Rounded.Language) },
                        trailing = {
                            Switch(
                                checked = settings.webServerLocalhostOnly,
                                onCheckedChange = { checked ->
                                    scope.launch {
                                        settingsStore.update {
                                            it.copy(webServerLocalhostOnly = checked)
                                        }
                                    }
                                },
                                enabled = !serverState.isRunning,
                            )
                        },
                    )
                    SettingGroupItem(
                        title = stringResource(R.string.setting_page_web_server_jwt_enable),
                        subtitle = stringResource(R.string.setting_page_web_server_jwt_enable_desc),
                        icon = { SettingGroupIcon(Icons.Rounded.Lock) },
                        trailing = {
                            Switch(
                                checked = settings.webServerJwtEnabled,
                                onCheckedChange = { checked ->
                                    scope.launch {
                                        settingsStore.update {
                                            it.copy(webServerJwtEnabled = checked)
                                        }
                                    }
                                },
                                // 运行中改这个开关不生效：jwtEnabled 是建 Ktor 模块时取的一次值。
                                // 所以在服务器停着的时候才允许改，没设密码时也不给开。
                                enabled = !serverState.isRunning &&
                                    (settings.webServerJwtEnabled || accessPasswordText.isNotBlank()),
                            )
                        },
                    )
                    SettingGroupInputItem(
                        title = stringResource(R.string.setting_page_web_server_password),
                        subtitle = stringResource(R.string.setting_page_web_server_password_desc),
                        icon = { SettingGroupIcon(Icons.Rounded.Lock) },
                    ) {
                        OutlinedTextField(
                            value = accessPasswordText,
                            onValueChange = { value ->
                                accessPasswordText = value
                                scope.launch {
                                    settingsStore.update {
                                        it.copy(
                                            webServerAccessPassword = value,
                                            webServerJwtEnabled = it.webServerJwtEnabled && value.isNotBlank()
                                        )
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            visualTransformation = if (passwordVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        imageVector = if (passwordVisible) HugeIcons.ViewOff else HugeIcons.View,
                                        contentDescription = null,
                                    )
                                }
                            },
                            singleLine = true,
                            // 运行中改密码会让所有已签发的 token 立刻失效（每次请求读当前密码），
                            // 所以停止服务器后才允许改。
                            enabled = !serverState.isRunning,
                            isError = settings.webServerJwtEnabled && accessPasswordText.isBlank(),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            item("address") {
                SettingsGroup(title = "地址") {
                    if (serverState.isRunning) {
                        val port = serverState.port
                        if (!serverState.localhostOnly) {
                            val lanUrl = "http://${serverState.address ?: "localhost"}:$port"
                            SettingGroupItem(
                                title = stringResource(R.string.setting_page_web_server_lan_address),
                                subtitle = lanUrl,
                                icon = { SettingGroupIcon(Icons.Rounded.Public) },
                                onClick = { copyUrl(lanUrl) },
                            )
                            if (serverState.hostname != null) {
                                val mdnsUrl = "http://${serverState.hostname}:$port"
                                SettingGroupItem(
                                    title = stringResource(R.string.setting_page_web_server_mdns_address),
                                    subtitle = mdnsUrl,
                                    icon = { SettingGroupIcon(Icons.Rounded.Language) },
                                    onClick = { copyUrl(mdnsUrl) },
                                )
                            }
                        }
                        val localUrl = "http://localhost:$port"
                        SettingGroupItem(
                            title = stringResource(R.string.setting_page_web_server_local_address),
                            subtitle = localUrl,
                            icon = { SettingGroupIcon(Icons.Rounded.Language) },
                            onClick = { copyUrl(localUrl) },
                        )
                    } else {
                        SettingGroupItem(
                            title = stringResource(R.string.setting_page_web_server_lan_address),
                            subtitle = "启动服务器以获取可访问的地址。",
                            icon = { SettingGroupIcon(Icons.Rounded.Public) },
                        )
                    }
                }
            }

            item("note") {
                SettingsGroup(title = "说明") {
                    SettingGroupItem(
                        title = stringResource(R.string.setting_page_web_server_address_note),
                        subtitle = stringResource(R.string.setting_page_web_server_address_note_desc),
                        icon = { SettingGroupIcon(Icons.Rounded.Info) },
                    )
                }
            }

            if (serverState.error != null) {
                item("error") {
                    SettingsGroup(title = "错误") {
                        SettingGroupItem(
                            title = stringResource(R.string.setting_page_web_server_error),
                            subtitle = serverState.error ?: "",
                            icon = { SettingGroupIcon(Icons.Rounded.Warning) },
                        )
                    }
                }
            }
        }
    }
}
