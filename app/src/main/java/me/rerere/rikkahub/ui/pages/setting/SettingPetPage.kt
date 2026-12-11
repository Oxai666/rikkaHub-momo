package me.rerere.rikkahub.ui.pages.setting

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.pet.PetOverlayService
import me.rerere.rikkahub.pet.PetMood
import me.rerere.rikkahub.pet.PetPack
import me.rerere.rikkahub.pet.PetPackRepository
import me.rerere.rikkahub.pet.PetPreferences
import me.rerere.rikkahub.pet.PetSpriteView
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import kotlin.math.roundToInt

@Composable
fun SettingPetPage() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val repository = remember { PetPackRepository(context) }
    var packs by remember { mutableStateOf<List<PetPack>>(emptyList()) }
    var enabled by remember { mutableStateOf(PetPreferences.isEnabled(context)) }
    var selectedId by remember { mutableStateOf(PetPreferences.packId(context)) }
    var overlayAllowed by remember { mutableStateOf(PetPreferences.canDrawOverlays(context)) }
    var pendingEnable by remember { mutableStateOf(false) }
    val serviceRunning by PetOverlayService.running.collectAsStateWithLifecycle()
    val serviceError by PetOverlayService.lastError.collectAsStateWithLifecycle()
    var sizePercent by remember { mutableStateOf(PetPreferences.sizePercent(context)) }
    var sizePreset by remember {
        mutableStateOf(
            when (sizePercent) {
                70 -> 0
                100 -> 1
                140 -> 2
                else -> 3
            }
        )
    }

    LaunchedEffect(Unit) {
        packs = repository.packs()
        if (selectedId == null) selectedId = repository.pack(null)?.id ?: packs.firstOrNull()?.id
    }

    fun startOrStop(next: Boolean) {
        enabled = next
        PetPreferences.setEnabled(context, next)
        if (next) PetOverlayService.start(context) else PetOverlayService.stop(context)
    }

    fun requestOverlay() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )
        context.startActivity(intent)
    }

    fun changeEnabled(next: Boolean) {
        if (next && !Settings.canDrawOverlays(context)) {
            pendingEnable = true
            requestOverlay()
            return
        }
        startOrStop(next)
    }

    fun applySize(percent: Int) {
        val next = percent.coerceIn(40, 300)
        sizePercent = next
        PetPreferences.setSizePercent(context, next)
        if (enabled && overlayAllowed) PetOverlayService.reload(context)
    }

    val selectedPack = packs.firstOrNull { it.id == selectedId } ?: packs.firstOrNull()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayAllowed = Settings.canDrawOverlays(context)
                if (pendingEnable && overlayAllowed) {
                    pendingEnable = false
                    startOrStop(true)
                } else if (enabled && overlayAllowed && !PetOverlayService.running.value) {
                    // 服务被系统/厂商清理后，回到设置页自动补起
                    PetOverlayService.start(context)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.pet_settings_title)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                CardGroup {
                    switchItem(
                        checked = enabled,
                        onCheckedChange = ::changeEnabled,
                        supportingContent = {
                            Text(
                                if (overlayAllowed) {
                                    stringResource(R.string.pet_enable_desc)
                                } else {
                                    stringResource(R.string.pet_overlay_required)
                                }
                            )
                        },
                        headlineContent = { Text(stringResource(R.string.pet_enable)) },
                    )
                    item(
                        onClick = { requestOverlay() },
                        headlineContent = { Text(stringResource(R.string.pet_overlay_permission)) },
                        supportingContent = {
                            Text(
                                if (overlayAllowed) {
                                    stringResource(R.string.pet_overlay_granted)
                                } else {
                                    stringResource(R.string.pet_overlay_tap_to_grant)
                                }
                            )
                        },
                        trailingContent = {
                            if (!overlayAllowed) {
                                TextButton(onClick = { requestOverlay() }) {
                                    Text(stringResource(R.string.pet_overlay_grant))
                                }
                            }
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.pet_service_status)) },
                        supportingContent = {
                            Text(
                                when {
                                    !enabled -> stringResource(R.string.pet_service_disabled)
                                    !overlayAllowed -> stringResource(R.string.pet_overlay_required)
                                    serviceRunning -> stringResource(R.string.pet_service_running)
                                    serviceError != null -> serviceError!!
                                    else -> stringResource(R.string.pet_service_stopped)
                                }
                            )
                        },
                        trailingContent = {
                            if (enabled && overlayAllowed) {
                                TextButton(onClick = { PetOverlayService.start(context) }) {
                                    Text(stringResource(R.string.pet_restart))
                                }
                            }
                        },
                    )
                }
            }

            item {
                CardGroup {
                    formItem(
                        headlineContent = { Text(stringResource(R.string.pet_size)) },
                    ) {
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            listOf(
                                R.string.pet_size_small,
                                R.string.pet_size_standard,
                                R.string.pet_size_large,
                                R.string.pet_size_custom,
                            ).forEachIndexed { index, label ->
                                SegmentedButton(
                                    selected = sizePreset == index,
                                    onClick = {
                                        sizePreset = index
                                        when (index) {
                                            0 -> applySize(70)
                                            1 -> applySize(100)
                                            2 -> applySize(140)
                                            else -> Unit
                                        }
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = 4,
                                    ),
                                ) {
                                    Text(stringResource(label))
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(210.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            selectedPack?.let { pack ->
                                AndroidView(
                                    modifier = Modifier.fillMaxWidth().height(210.dp),
                                    factory = { ctx ->
                                        PetSpriteView(ctx, repository, pack).apply {
                                            setSizePercent(sizePercent)
                                            setBaseMood(PetMood.IDLE)
                                        }
                                    },
                                    update = { view ->
                                        view.setPack(pack)
                                        view.setSizePercent(sizePercent)
                                    },
                                )
                            }
                        }

                        if (sizePreset == 3) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(stringResource(R.string.pet_custom_size))
                                    Text("$sizePercent%")
                                }
                                Slider(
                                    value = sizePercent.toFloat(),
                                    onValueChange = { sizePercent = it.roundToInt() },
                                    onValueChangeFinished = { applySize(sizePercent) },
                                    valueRange = 40f..300f,
                                )
                            }
                        }
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.pet_choose),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(R.string.pet_choose_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                CardGroup {
                    packs.forEach { pack ->
                        item(
                            onClick = {
                                selectedId = pack.id
                                PetPreferences.setPackId(context, pack.id)
                                if (enabled && overlayAllowed) {
                                    PetOverlayService.reload(context)
                                }
                            },
                            headlineContent = { Text(pack.name.ifBlank { pack.id }) },
                            supportingContent = {
                                Text(
                                    buildString {
                                        append(pack.id)
                                        if (pack.author.isNotBlank()) append(" · ").append(pack.author)
                                        append(" · ").append(pack.animations.size).append(" anims")
                                    }
                                )
                            },
                            trailingContent = {
                                RadioButton(
                                    selected = selectedId == pack.id,
                                    onClick = {
                                        selectedId = pack.id
                                        PetPreferences.setPackId(context, pack.id)
                                        if (enabled && overlayAllowed) {
                                            PetOverlayService.reload(context)
                                        }
                                    },
                                )
                            },
                        )
                    }
                    if (packs.isEmpty()) {
                        item(
                            headlineContent = { Text(stringResource(R.string.pet_no_packs)) },
                        )
                    }
                }
            }
        }
    }
}
