package com.kuromify.kuromix.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.kuromify.kuromix.code.CodeState
import com.kuromify.kuromix.core.CodeDisplayMode
import com.kuromify.kuromix.core.RearController
import com.kuromify.kuromix.core.Settings
import com.kuromify.kuromix.data.AppInfo
import com.kuromify.kuromix.data.AppRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.utils.overScrollVertical
import kotlin.math.roundToInt

/**
 * Code Mirror module: when a QR or barcode is open in a watched app (Google Wallet, banks...),
 * it is shown on the rear screen so a scanner can read it.
 */
@OptIn(ExperimentalScrollBarApi::class)
@Composable
fun CodeMirrorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val enabled by Settings.codeMirrorEnabled.flow.collectAsState()
    val modeName by Settings.codeDisplayMode.flow.collectAsState()
    val mode = runCatching { CodeDisplayMode.valueOf(modeName) }.getOrDefault(CodeDisplayMode.RERENDER)
    val watched by Settings.watchedApps.flow.collectAsState()
    val interval by Settings.scanIntervalMs.flow.collectAsState()
    val bright by Settings.codeMaxBrightness.flow.collectAsState()
    val status by CodeState.status.collectAsState()
    val current by CodeState.current.collectAsState()
    var picking by remember { mutableStateOf(false) }

    val scrollBehavior = MiuixScrollBehavior()
    val lazyListState = rememberLazyListState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = "Code Mirror",
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = MiuixIcons.Back, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = lazyListState,
                modifier = Modifier
                    .fillMaxSize()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 16.dp
                )
            ) {
                item {
                    SetupCard(needsNotifications = false, needsAccessibility = true)
                }

                item {
                    SmallTitle(text = "CODE MIRROR")
                    Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                        SwitchPreference(
                            title = "Mirror codes automatically",
                            summary = "Open a QR or barcode in a watched app and it shows on the rear screen",
                            checked = enabled,
                            onCheckedChange = { Settings.codeMirrorEnabled.value = it }
                        )
                        BasicComponent(
                            title = "Status",
                            summary = status + (current?.let {
                                "\nOn rear now: ${it.format.name.replace('_', ' ')} from ${it.sourceLabel}"
                            } ?: "")
                        )
                        if (current != null) {
                            ArrowPreference(
                                title = "Hide from rear screen",
                                onClick = { RearController.close() }
                            )
                        }
                    }
                }

                item {
                    SmallTitle(text = "WATCHED APPS")
                    Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                        watched.sortedBy { appLabel(context, it).lowercase() }.forEach { pkg ->
                            AppRow(
                                pkg = pkg,
                                label = appLabel(context, pkg),
                                endAction = {
                                    IconButton(onClick = { Settings.watchedApps.value = watched - pkg }) {
                                        Icon(imageVector = MiuixIcons.Close, contentDescription = "Remove")
                                    }
                                }
                            )
                        }
                        ArrowPreference(
                            title = "Add app",
                            summary = "Bank, wallet, airline…",
                            onClick = { picking = true }
                        )
                    }
                    BasicComponent(
                        summary = "Most bank apps block screenshots. Add each one to KuroMix's LSPosed scope too, " +
                            "then force-stop it."
                    )
                }

                item {
                    SmallTitle(text = "ON THE REAR SCREEN")
                    Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                        OverlayDropdownPreference(
                            title = "Show codes as",
                            summary = mode.label,
                            items = CodeDisplayMode.entries.map { it.label },
                            selectedIndex = CodeDisplayMode.entries.indexOf(mode),
                            onSelectedIndexChange = { Settings.codeDisplayMode.value = CodeDisplayMode.entries[it].name }
                        )
                        SwitchPreference(
                            title = "Full brightness for codes",
                            checked = bright,
                            onCheckedChange = { Settings.codeMaxBrightness.value = it }
                        )
                        SliderPreference(
                            title = "Scan every",
                            summary = "$interval ms",
                            value = interval.toFloat(),
                            onValueChange = { Settings.scanIntervalMs.value = ((it / 100).roundToInt() * 100) },
                            valueRange = 400f..2000f,
                            steps = 15
                        )
                    }
                    BasicComponent(
                        summary = "You can also share a screenshot or photo of a code to KuroMix, " +
                            "or press and hold the code on the rear screen to hide it."
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }

            // Overlays must be inside the Scaffold, which hosts MiuiX popups
            if (picking) {
                AppPickerSheet(
                    exclude = watched,
                    onDismiss = { picking = false },
                    onPick = { Settings.watchedApps.value = watched + it }
                )
            }

            VerticalScrollBar(
                adapter = rememberScrollBarAdapter(lazyListState),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
            )
        }
    }

}

internal fun appLabel(ctx: Context, pkg: String): String = runCatching {
    ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

@Composable
internal fun AppRow(
    pkg: String,
    label: String,
    onClick: (() -> Unit)? = null,
    endAction: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    var icon by remember(pkg) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(pkg) {
        icon = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    BasicComponent(
        modifier = Modifier.fillMaxWidth(),
        title = label,
        summary = pkg,
        startAction = {
            Box(Modifier.size(40.dp).padding(end = 12.dp)) {
                icon?.let { Image(bitmap = it, contentDescription = label, modifier = Modifier.fillMaxSize()) }
            }
        },
        endActions = { endAction() },
        onClick = onClick
    )
}

@Composable
internal fun AppPickerSheet(exclude: Set<String>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val context = LocalContext.current
    var show by remember { mutableStateOf(true) }
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.Default) {
            AppRepository.launchableApps(context).filter { it.packageName != context.packageName }
        }
    }
    OverlayBottomSheet(
        show = show,
        title = "Add app",
        onDismissRequest = { show = false },
        onDismissFinished = onDismiss
    ) {
        TextField(
            value = query,
            onValueChange = { query = it },
            label = "Search applications...",
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
        )
        val list = apps
        if (list == null) {
            BasicComponent(title = "Loading…")
        } else {
            val shown = list.filter {
                it.packageName !in exclude &&
                    (query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true))
            }
            Card {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(shown, key = { it.packageName }) { app ->
                        AppRow(
                            pkg = app.packageName,
                            label = app.label,
                            onClick = {
                                onPick(app.packageName)
                                show = false
                            }
                        )
                    }
                }
            }
        }
        TextButton(
            text = "Cancel",
            onClick = { show = false },
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            colors = ButtonDefaults.textButtonColorsPrimary()
        )
    }
}
