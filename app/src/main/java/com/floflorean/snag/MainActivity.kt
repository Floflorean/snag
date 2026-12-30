package com.floflorean.snag

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.floflorean.snag.engine.MediaStorage
import com.floflorean.snag.ui.SnagTab
import com.floflorean.snag.ui.SnagViewModel
import com.floflorean.snag.ui.components.RadialThemeRevealHost
import com.floflorean.snag.ui.components.SettingsSheet
import com.floflorean.snag.ui.components.ThemeArtPill
import com.floflorean.snag.ui.components.rememberAppHaptics
import com.floflorean.snag.ui.components.tactileScale
import com.floflorean.snag.ui.screens.DownloadScreen
import com.floflorean.snag.ui.screens.HistoryScreen
import com.floflorean.snag.ui.theme.SnagTheme
import com.floflorean.snag.ui.theme.SnagType
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private val viewModel: SnagViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        requestHighestRefreshRate()
        ingestHandoffIntent(intent)

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val snackbarHostState = remember { SnackbarHostState() }
            val saveableStateHolder = rememberSaveableStateHolder()
            val haptics = rememberAppHaptics()
            val context = LocalContext.current
            var showSettings by rememberSaveable { mutableStateOf(false) }

            val igLoginLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult()
            ) { result ->
                if (result.resultCode == RESULT_OK) {
                    viewModel.onInstagramSessionChanged(true)
                }
            }

            LaunchedEffect(uiState.isDarkAmoled) {
                enableEdgeToEdge(
                    statusBarStyle = if (uiState.isDarkAmoled) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (uiState.isDarkAmoled) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
            }

            LaunchedEffect(Unit) {
                viewModel.haptics.collectLatest { ok ->
                    if (ok) haptics.confirm() else haptics.reject()
                }
            }

            LaunchedEffect(Unit) {
                viewModel.notices.collectLatest { notice ->
                    val res = snackbarHostState.showSnackbar(
                        message = notice.message,
                        actionLabel = if (notice.allowUndo) "Undo" else null,
                        duration = if (notice.allowUndo) SnackbarDuration.Long else SnackbarDuration.Short
                    )
                    if (res == SnackbarResult.ActionPerformed && notice.allowUndo) {
                        viewModel.undo()
                    } else if (notice.allowUndo) {
                        viewModel.onNoticeDismissedWithoutUndo()
                    }
                }
            }

            fun pasteFromClipboard() {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                if (!text.isNullOrBlank()) {
                    viewModel.submitUrl(text, autoDownload = true)
                } else {
                    viewModel.notify("Clipboard is empty")
                }
            }

            RadialThemeRevealHost(
                isDark = uiState.isDarkAmoled,
                onFlipTheme = { dark -> viewModel.toggleTheme(dark) }
            ) { triggerReveal ->
                SnagTheme(darkAmoled = uiState.isDarkAmoled) {
                    val colors = SnagTheme.colors

                    if (showSettings) {
                        SettingsSheet(
                            autoDownloadOnShare = uiState.autoDownloadOnShare,
                            saveToGallery = uiState.saveToGallery,
                            convertGifsToGif = uiState.convertGifsToGif,
                            hasInstagramSession = uiState.hasInstagramSession,
                            historyCount = uiState.history.size,
                            onDismiss = { showSettings = false },
                            onToggleAutoDownload = viewModel::toggleAutoDownloadOnShare,
                            onToggleSaveToGallery = viewModel::toggleSaveToGallery,
                            onToggleConvertGifsToGif = viewModel::toggleConvertGifsToGif,
                            onInstagramSignIn = {
                                igLoginLauncher.launch(Intent(context, InstagramLoginActivity::class.java))
                            },
                            onInstagramSignOut = viewModel::signOutInstagram,
                            onClearHistory = viewModel::clearHistory
                        )
                    }

                    Scaffold(
                        containerColor = colors.bg,
                        snackbarHost = {
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.padding(bottom = 72.dp)
                            )
                        },
                        topBar = {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.bg)
                                    .statusBarsPadding()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    ThemeArtPill(
                                        isDark = uiState.isDarkAmoled,
                                        onToggle = { center -> triggerReveal(center) }
                                    )

                                    Text(
                                        text = "Snag",
                                        color = colors.textPrimary,
                                        style = SnagType.TitleNav
                                    )

                                    // Matched 68x48dp slot wrapping borderless 60x28dp (Paste | Settings) capsule
                                    Box(
                                        modifier = Modifier
                                            .width(68.dp)
                                            .height(48.dp),
                                        contentAlignment = Alignment.CenterEnd
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .width(60.dp)
                                                .height(28.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(if (colors.isDark) colors.surfaceCard else colors.surfaceHigh),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight(),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.ContentPaste,
                                                    contentDescription = null,
                                                    tint = if (uiState.isLoading) colors.textTertiary else colors.accent,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                            VerticalDivider(
                                                modifier = Modifier.height(14.dp),
                                                thickness = 0.5.dp,
                                                color = colors.dividerStrong
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight(),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Settings,
                                                    contentDescription = null,
                                                    tint = if (uiState.isLoading) colors.textTertiary else colors.textSecondary,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }

                                        Row(
                                            modifier = Modifier
                                                .width(60.dp)
                                                .fillMaxHeight()
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight()
                                                    .semantics {
                                                        contentDescription = "Paste link"
                                                        role = Role.Button
                                                    }
                                                    .clickable(
                                                        enabled = !uiState.isLoading,
                                                        interactionSource = remember { MutableInteractionSource() },
                                                        indication = null
                                                    ) {
                                                        haptics.tick()
                                                        pasteFromClipboard()
                                                    }
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight()
                                                    .semantics {
                                                        contentDescription = "Settings"
                                                        role = Role.Button
                                                    }
                                                    .clickable(
                                                        enabled = !uiState.isLoading,
                                                        interactionSource = remember { MutableInteractionSource() },
                                                        indication = null
                                                    ) {
                                                        haptics.tick()
                                                        showSettings = true
                                                    }
                                            )
                                        }
                                    }
                                }
                                HorizontalDivider(thickness = 0.5.dp, color = colors.divider)
                            }
                        }
                    ) { innerPadding ->
                        val navBottom = innerPadding.calculateBottomPadding()
                        val pillBottomPadding = if (navBottom > 24.dp) navBottom + 10.dp else maxOf(navBottom, 16.dp)
                        val bottomClearance = pillBottomPadding + 68.dp

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = innerPadding.calculateTopPadding())
                        ) {
                            if (uiState.isLoading) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(color = colors.accent)
                                }
                            } else {
                                AnimatedContent(
                                    targetState = uiState.activeTab,
                                    transitionSpec = {
                                        (fadeIn(tween(160)) + scaleIn(initialScale = 0.985f, animationSpec = tween(160))) togetherWith
                                            fadeOut(tween(110))
                                    },
                                    label = "tabTransition",
                                    modifier = Modifier.fillMaxSize()
                                ) { tab ->
                                    saveableStateHolder.SaveableStateProvider(tab.name) {
                                        when (tab) {
                                            SnagTab.DOWNLOAD -> DownloadScreen(
                                                uiState = uiState,
                                                onUrlChange = viewModel::updateUrlInput,
                                                onPasteAndFetch = { pasteFromClipboard() },
                                                onSubmitUrl = { url -> viewModel.submitUrl(url, autoDownload = true) },
                                                onToggleSelectItem = viewModel::toggleSelectedItem,
                                                onDownloadSelected = viewModel::downloadSelected,
                                                onCancelJob = viewModel::cancelActiveJob,
                                                onResetJob = viewModel::clearJob,
                                                onInstagramSignIn = {
                                                    igLoginLauncher.launch(Intent(context, InstagramLoginActivity::class.java))
                                                },
                                                onOpenMedia = { item ->
                                                    if (!MediaStorage.openMedia(context, item)) {
                                                        viewModel.notify("Could not open media file")
                                                    }
                                                },
                                                onShareMedia = { items ->
                                                    if (!MediaStorage.shareMedia(context, items)) {
                                                        viewModel.notify("Could not share media file")
                                                    }
                                                },
                                                onSeeAllHistory = { viewModel.setTab(SnagTab.HISTORY) },
                                                bottomContentPadding = bottomClearance
                                            )

                                            SnagTab.HISTORY -> HistoryScreen(
                                                uiState = uiState,
                                                onSelectFilter = viewModel::setHistoryFilter,
                                                onOpenItem = { item ->
                                                    if (!MediaStorage.openMedia(context, item)) {
                                                        viewModel.notify("File is no longer available")
                                                    }
                                                },
                                                onShareItem = { item ->
                                                    if (!MediaStorage.shareMedia(context, listOf(item))) {
                                                        viewModel.notify("File is no longer available to share")
                                                    }
                                                },
                                                onDeleteItem = viewModel::deleteHistoryItem,
                                                bottomContentPadding = bottomClearance
                                            )
                                        }
                                    }
                                }

                                // 2-tab Concentric Icon-Only Floating Pill Nav (Florean Mobile v2)
                                val density = LocalDensity.current
                                var pillInnerWidthPx by remember { mutableIntStateOf(0) }
                                val selectedTabIdx = SnagTab.entries.indexOf(uiState.activeTab).coerceAtLeast(0)
                                val animatedTabIdx by animateFloatAsState(
                                    targetValue = selectedTabIdx.toFloat(),
                                    animationSpec = spring(
                                        dampingRatio = 0.78f,
                                        stiffness = Spring.StiffnessMediumLow
                                    ),
                                    label = "floatingNavIndicator"
                                )

                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(
                                                    ComposeColor.Transparent,
                                                    colors.bg.copy(alpha = 0.82f),
                                                    colors.bg
                                                )
                                            )
                                        )
                                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = pillBottomPadding),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = colors.floatingPillBg,
                                        shadowElevation = if (colors.isDark) 10.dp else 12.dp,
                                        tonalElevation = 0.dp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(4.dp)
                                                .onSizeChanged { pillInnerWidthPx = it.width }
                                        ) {
                                            if (pillInnerWidthPx > 0) {
                                                val itemWidthPx = pillInnerWidthPx / SnagTab.entries.size.toFloat()
                                                Box(
                                                    modifier = Modifier
                                                        .width(with(density) { itemWidthPx.toDp() })
                                                        .fillMaxHeight()
                                                        .offset {
                                                            IntOffset(
                                                                (animatedTabIdx * itemWidthPx).roundToInt(),
                                                                0
                                                            )
                                                        }
                                                        .clip(CircleShape)
                                                        .background(colors.navIndicator)
                                                )
                                            }

                                            Row(
                                                modifier = Modifier.fillMaxSize(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                FloatingNavItem(
                                                    label = SnagTab.DOWNLOAD.label,
                                                    icon = Icons.Rounded.Download,
                                                    isSelected = uiState.activeTab == SnagTab.DOWNLOAD,
                                                    onClick = {
                                                        if (uiState.activeTab != SnagTab.DOWNLOAD) haptics.tick()
                                                        viewModel.setTab(SnagTab.DOWNLOAD)
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                )
                                                FloatingNavItem(
                                                    label = SnagTab.HISTORY.label,
                                                    icon = if (uiState.activeTab == SnagTab.HISTORY) Icons.Rounded.History else Icons.Outlined.History,
                                                    isSelected = uiState.activeTab == SnagTab.HISTORY,
                                                    onClick = {
                                                        if (uiState.activeTab != SnagTab.HISTORY) haptics.tick()
                                                        viewModel.setTab(SnagTab.HISTORY)
                                                    },
                                                    modifier = Modifier.weight(1f)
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
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshFromDisk()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ingestHandoffIntent(intent)
    }

    private fun ingestHandoffIntent(intent: Intent?) {
        val url = intent?.getStringExtra(EXTRA_HANDOFF_URL) ?: return
        intent.removeExtra(EXTRA_HANDOFF_URL)
        viewModel.submitUrl(url, autoDownload = true)
    }

    private fun requestHighestRefreshRate() {
        runCatching {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            }
            val currentMode = activeDisplay?.mode ?: return
            val bestMode = activeDisplay.supportedModes
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
            if (bestMode != null && bestMode.refreshRate > 60f) {
                val attrs = window.attributes
                attrs.preferredDisplayModeId = bestMode.modeId
                window.attributes = attrs
            }
        }
    }

    companion object {
        const val EXTRA_HANDOFF_URL = "com.floflorean.snag.EXTRA_HANDOFF_URL"
    }
}

@Composable
private fun FloatingNavItem(
    label: String,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SnagTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val iconScale by animateFloatAsState(
        targetValue = if (isSelected) 1.06f else 1f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "navIconScale"
    )

    Box(
        modifier = modifier
            .fillMaxHeight()
            .semantics {
                contentDescription = label
                role = Role.Tab
                selected = isSelected
            }
            .tactileScale(interactionSource, pressedScale = 0.91f)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.navIcon,
            modifier = Modifier
                .size(21.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                }
        )
    }
}
