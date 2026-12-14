package com.kuromify.kuromix.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import com.kuromify.kuromix.data.WhitelistManager
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.ScreenMirroring
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

class MainActivity : ComponentActivity() {

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    @OptIn(ExperimentalAnimationApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val whitelistManager = WhitelistManager(this)

        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            // Quick Cast is only offered while mirroring is enabled (Settings)
            val mirrorEnabled by whitelistManager.mirrorModuleEnabledFlow.collectAsState(initial = false)
            val tabs = if (mirrorEnabled) listOf(Tab.Dashboard, Tab.QuickCast, Tab.About)
            else listOf(Tab.Dashboard, Tab.About)
            val pagerState = rememberPagerState(pageCount = { tabs.size })
            val coroutineScope = rememberCoroutineScope()
            var activeSubScreen by remember { mutableStateOf<SubScreen?>(null) }
            val darkModePref by whitelistManager.darkModePrefFlow.collectAsState(initial = 0)
            val themeController = remember(darkModePref) {
                ThemeController(
                    colorSchemeMode = when (darkModePref) {
                        1 -> ColorSchemeMode.Light
                        2 -> ColorSchemeMode.Dark
                        else -> ColorSchemeMode.System
                    }
                )
            }

            BackHandler(enabled = activeSubScreen != null || pagerState.currentPage != 0) {
                if (activeSubScreen != null) {
                    activeSubScreen = null
                } else {
                    coroutineScope.launch {
                        pagerState.animateScrollToPage(0)
                    }
                }
            }

            MiuixTheme(controller = themeController) {
                AnimatedContent(
                    targetState = activeSubScreen,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        if (targetState != null) {
                            slideInHorizontally { it } togetherWith
                                slideOutHorizontally { -it / 3 }
                        } else {
                            slideInHorizontally { -it / 3 } togetherWith
                                slideOutHorizontally { it }
                        }
                    },
                    label = "settingsTransition"
                ) { subScreen ->
                    when (subScreen) {
                        SubScreen.Settings -> SettingsScreen(onBack = { activeSubScreen = null })
                        SubScreen.RearLyrics -> RearLyricsScreen(onBack = { activeSubScreen = null })
                        SubScreen.CodeMirror -> CodeMirrorScreen(onBack = { activeSubScreen = null })
                        null -> {
                            Scaffold(
                                bottomBar = {
                                    NavigationBar {
                                        tabs.forEachIndexed { index, tab ->
                                            NavigationBarItem(
                                                selected = pagerState.currentPage == index,
                                                onClick = {
                                                    if (pagerState.currentPage != index) {
                                                        coroutineScope.launch {
                                                            pagerState.animateScrollToPage(index)
                                                        }
                                                    }
                                                },
                                                icon = tab.icon,
                                                label = tab.label
                                            )
                                        }
                                    }
                                }
                            ) { padding ->
                                val bottomPadding = padding.calculateBottomPadding()
                                HorizontalPager(
                                    state = pagerState,
                                    modifier = Modifier.fillMaxSize()
                                ) { page ->
                                    when (tabs.getOrNull(page)) {
                                        Tab.Dashboard, null -> KuroMixDashboard(
                                            onNavigateToSettings = { activeSubScreen = SubScreen.Settings },
                                            onNavigateToRearLyrics = { activeSubScreen = SubScreen.RearLyrics },
                                            onNavigateToCodeMirror = { activeSubScreen = SubScreen.CodeMirror },
                                            bottomPadding = bottomPadding
                                        )
                                        Tab.QuickCast -> QuickCastScreen(bottomPadding = bottomPadding)
                                        Tab.About -> AboutScreen(
                                            bottomPadding = bottomPadding,
                                            onBack = {
                                                coroutineScope.launch {
                                                    pagerState.animateScrollToPage(0)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

enum class Tab(val label: String, val icon: ImageVector) {
    Dashboard("Dashboard", MiuixIcons.GridView),
    QuickCast("Quick Cast", MiuixIcons.ScreenMirroring),
    About("About", MiuixIcons.Info)
}

enum class SubScreen {
    Settings,
    RearLyrics,
    CodeMirror
}

