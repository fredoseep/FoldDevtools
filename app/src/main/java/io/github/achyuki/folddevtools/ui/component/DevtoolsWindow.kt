package io.github.achyuki.folddevtools.ui.component

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.achyuki.folddevtools.TAG
import io.github.achyuki.folddevtools.preferences
import io.github.achyuki.folddevtools.ui.lifecycle.CustomLifecycleOwner
import io.github.achyuki.folddevtools.ui.lifecycle.CustomSavedStateRegistryOwner
import io.github.achyuki.folddevtools.ui.lifecycle.CustomViewModelStoreOwner
import io.github.achyuki.folddevtools.ui.screen.FloatScreen
import io.github.achyuki.folddevtools.ui.screen.decode
import io.github.achyuki.folddevtools.ui.theme.AppTheme

const val PREF_FLOAT_MODE = "floatmode"

object DevtoolsWindow {
    private lateinit var windowManager: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private var composeView: ComposeView? = null
    private var windowState by mutableStateOf(WindowState.FULLSCREEN)
    private var previousExpandedState = WindowState.FULLSCREEN
    private var windowTitle by mutableStateOf("Devtools")
    private var isToolbarHidden by mutableStateOf(false)
    private var showControlsStrip by mutableStateOf(false)
    private var hasFocus = false
    private lateinit var floatingSize: Size
    private var floatingPos = Position(0, 0)
    private var minimizedPos = Position(0, 0)
    private var switchButtonYPx by mutableIntStateOf(0)
    private val minimizedSize = Size(72.dp, 38.dp)

    class Size(w: Dp, h: Dp) {
        var wPx: Int = (w.value * density).toInt()
        var hPx: Int = (h.value * density).toInt()
        var wDp: Dp
            get() = (wPx / density).dp
            set(v) {
                wPx = (v.value * density).toInt()
            }
        var hDp: Dp
            get() = (hPx / density).dp
            set(v) {
                hPx = (v.value * density).toInt()
            }

        companion object {
            val density: Float
                get() = Resources.getSystem().displayMetrics.density

            fun fromPx(widthPx: Int, heightPx: Int): Size =
                Size((widthPx / density).dp, (heightPx / density).dp)
        }
    }

    data class Position(var x: Int, var y: Int)

    private enum class WindowState {
        FULLSCREEN,
        HALF_SCREEN,
        FLOATING,
        MINIMIZED
    }

    private fun getUsableScreenSizePx(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            val w = (metrics.bounds.width() - insets.left - insets.right).coerceAtLeast(300)
            val h = (metrics.bounds.height() - insets.top - insets.bottom).coerceAtLeast(300)
            w to h
        } else {
            val dm = Resources.getSystem().displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun initial() {
        val defaultMode = when (preferences.getString(PREF_FLOAT_MODE, "Fullscreen")) {
            "Half screen" -> WindowState.HALF_SCREEN
            "Floating" -> WindowState.FLOATING
            else -> WindowState.FULLSCREEN
        }
        windowState = defaultMode
        previousExpandedState = defaultMode
        isToolbarHidden = false
        showControlsStrip = false
        hasFocus = false

        val (usableW, usableH) = getUsableScreenSizePx()
        val density = Size.density
        val defaultFloatW = (usableW * 0.94f).toInt().coerceAtMost((420 * density).toInt())
        val defaultFloatH = (usableH * 0.56f).toInt().coerceAtMost((480 * density).toInt())
        floatingSize = Size.fromPx(defaultFloatW, defaultFloatH)
        floatingPos = Position(
            ((usableW - defaultFloatW) / 2).coerceAtLeast(0),
            ((usableH - defaultFloatH) / 3).coerceAtLeast(0)
        )
        val defaultSwitchY = (usableH * 0.68f).toInt()
        switchButtonYPx = defaultSwitchY
        minimizedPos = Position(
            (usableW - minimizedSize.wPx - (6 * density).toInt()).coerceAtLeast(0),
            defaultSwitchY
        )
    }

    fun launch(context: Context, windowTitle: String) {
        if (composeView != null) close()

        if (!Settings.canDrawOverlays(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        }

        windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        initial()
        this.windowTitle = windowTitle

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        composeView = ComposeView(context).apply {
            setViewTreeLifecycleOwner(CustomLifecycleOwner())
            setViewTreeSavedStateRegistryOwner(CustomSavedStateRegistryOwner())
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_OUTSIDE && hasFocus) {
                    setWindowFocus(false)
                    hasFocus = false
                }
                false
            }
            setContent {
                val viewModelStoreOwner = remember { CustomViewModelStoreOwner() }
                CompositionLocalProvider(
                    LocalViewModelStoreOwner provides viewModelStoreOwner
                ) {
                    AppTheme {
                        val isExpanded = windowState != WindowState.MINIMIZED
                        ExpandedWindow(windowTitle, isExpanded)
                        if (!isExpanded) {
                            MinimizedWindow()
                        }
                    }
                }
            }
        }
        windowManager.addView(composeView, params)
        updateWindowLayout()
    }

    fun close() {
        try {
            composeView?.let { windowManager.removeView(it) }
            composeView = null
        } catch (_: Exception) {
        }
    }

    private fun setWindowMode(newState: WindowState) {
        if (windowState == WindowState.FLOATING && newState != WindowState.FLOATING) {
            floatingPos = Position(params.x, params.y)
        } else if (windowState == WindowState.MINIMIZED && newState != WindowState.MINIMIZED) {
            minimizedPos = Position(params.x, params.y)
            switchButtonYPx = params.y
        }

        if (newState == WindowState.MINIMIZED) {
            val (usableW, _) = getUsableScreenSizePx()
            val density = Size.density
            minimizedPos.x = (usableW - minimizedSize.wPx - (6 * density).toInt()).coerceAtLeast(0)
            minimizedPos.y = switchButtonYPx
        }

        if (newState != WindowState.MINIMIZED) {
            previousExpandedState = newState
        }
        if (newState != WindowState.FULLSCREEN) {
            isToolbarHidden = false
        }
        if (newState == WindowState.MINIMIZED && hasFocus) {
            hasFocus = false
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        windowState = newState
        updateWindowLayout()
    }

    private fun minimize() = setWindowMode(WindowState.MINIMIZED)

    private fun restoreFromMinimized() = setWindowMode(previousExpandedState)

    private fun toggleFullscreen() {
        if (windowState == WindowState.FULLSCREEN) {
            setWindowMode(WindowState.HALF_SCREEN)
        } else {
            setWindowMode(WindowState.FULLSCREEN)
        }
    }

    private fun setWindowFocus(setFocus: Boolean) {
        Log.i(TAG, "setFocus $setFocus")
        if (setFocus) {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        updateWindowLayout()
    }

    private fun updateWindowLayout() {
        composeView?.let { view ->
            val (usableW, usableH) = getUsableScreenSizePx()
            when (windowState) {
                WindowState.FULLSCREEN -> {
                    params.x = 0
                    params.y = 0
                    params.width = WindowManager.LayoutParams.MATCH_PARENT
                    params.height = WindowManager.LayoutParams.MATCH_PARENT
                }
                WindowState.HALF_SCREEN -> {
                    val halfH = (usableH * 0.54f).toInt().coerceAtLeast(300)
                    params.x = 0
                    params.y = (usableH - halfH).coerceAtLeast(0)
                    params.width = WindowManager.LayoutParams.MATCH_PARENT
                    params.height = halfH
                }
                WindowState.FLOATING -> {
                    floatingSize.wPx = floatingSize.wPx.coerceIn(320, usableW)
                    floatingSize.hPx = floatingSize.hPx.coerceIn(240, usableH)
                    floatingPos.x = floatingPos.x.coerceIn(0, (usableW - floatingSize.wPx).coerceAtLeast(0))
                    floatingPos.y = floatingPos.y.coerceIn(0, (usableH - floatingSize.hPx).coerceAtLeast(0))
                    params.x = floatingPos.x
                    params.y = floatingPos.y
                    params.width = floatingSize.wPx
                    params.height = floatingSize.hPx
                }
                WindowState.MINIMIZED -> {
                    minimizedPos.x = minimizedPos.x.coerceIn(0, (usableW - minimizedSize.wPx).coerceAtLeast(0))
                    minimizedPos.y = minimizedPos.y.coerceIn(0, (usableH - minimizedSize.hPx).coerceAtLeast(0))
                    params.x = minimizedPos.x
                    params.y = minimizedPos.y
                    params.width = minimizedSize.wPx
                    params.height = minimizedSize.hPx
                }
            }
            try {
                windowManager.updateViewLayout(view, params)
            } catch (e: Exception) {
                Log.w(TAG, "updateViewLayout failed: ${e.message}")
            }
        }
    }

    @Composable
    private fun ExpandedWindow(windowTitleStr: String, visible: Boolean) {
        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val isFrontend = backStackEntry?.destination?.route?.startsWith(FloatScreen.Frontend.route) == true
        val webViewController = rememberDevtoolsWebViewController()
        val isFullscreen = windowState == WindowState.FULLSCREEN
        val shape = if (isFullscreen) {
            RoundedCornerShape(0.dp)
        } else if (windowState == WindowState.HALF_SCREEN) {
            RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
        } else {
            RoundedCornerShape(12.dp)
        }

        val containerModifier = if (visible) {
            Modifier.fillMaxSize()
        } else {
            Modifier.size(0.dp)
        }

        Surface(
            modifier = containerModifier,
            shape = shape,
            tonalElevation = if (isFullscreen) 0.dp else 6.dp,
            shadowElevation = if (isFullscreen) 0.dp else 8.dp,
            color = MaterialTheme.colorScheme.background
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInteropFilter { event ->
                        if (event.action == MotionEvent.ACTION_DOWN && !hasFocus) {
                            setWindowFocus(true)
                            hasFocus = true
                        }
                        false
                    }
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (!(isFullscreen && isToolbarHidden)) {
                        WindowTitleBar(
                            title = windowTitle,
                            isFullscreen = isFullscreen,
                            isFloating = windowState == WindowState.FLOATING,
                            canGoBack = isFrontend,
                            showControls = showControlsStrip,
                            onBack = {
                                if (!webViewController.goBack()) {
                                    navController.popBackStack()
                                }
                            },
                            onToggleControls = { showControlsStrip = !showControlsStrip },
                            onToggleFullscreen = { toggleFullscreen() },
                            onMinimize = { minimize() },
                            onClose = { close() },
                            onDrag = { dx, dy ->
                                if (windowState == WindowState.FLOATING) {
                                    floatingPos.x += dx
                                    floatingPos.y += dy
                                    updateWindowLayout()
                                }
                            }
                        )

                        AnimatedVisibility(visible = showControlsStrip) {
                            QuickControlsStrip(
                                currentState = windowState,
                                isFrontend = isFrontend,
                                scalePercent = webViewController.scalePercent,
                                hideScreencast = webViewController.hideScreencast,
                                onSelectState = { setWindowMode(it) },
                                onZoomOut = { webViewController.zoomOut() },
                                onZoomReset = { webViewController.resetZoom() },
                                onZoomIn = { webViewController.zoomIn() },
                                onToggleScreencast = { webViewController.toggleScreencastVisibility() },
                                onReload = { webViewController.reload() },
                                onHideToolbar = {
                                    if (windowState != WindowState.FULLSCREEN) {
                                        setWindowMode(WindowState.FULLSCREEN)
                                    }
                                    showControlsStrip = false
                                    isToolbarHidden = true
                                }
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        NavHost(
                            navController = navController,
                            startDestination = FloatScreen.Page.route,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            composable(FloatScreen.Page.route) {
                                windowTitle = windowTitleStr
                                AttachPageList(navController)
                            }
                            composable(
                                route = "${FloatScreen.Frontend.route}?title={title}&url={url}",
                                arguments = listOf(
                                    navArgument("title") {
                                        type = NavType.StringType
                                    },
                                    navArgument("url") {
                                        type = NavType.StringType
                                    }
                                )
                            ) {
                                windowTitle = decode(it.arguments!!.getString("title")!!)
                                val url = decode(it.arguments!!.getString("url")!!)
                                DevtoolsFrontend(
                                    url = url,
                                    controller = webViewController,
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }
                    }
                }

                // Thumb-friendly right-edge quick switch pill (Fullscreen -> Browser)
                if (isFullscreen) {
                    val (_, usableH) = getUsableScreenSizePx()
                    val clampedY = switchButtonYPx.coerceIn(
                        (48 * Size.density).toInt(),
                        (usableH - minimizedSize.hPx - (48 * Size.density).toInt()).coerceAtLeast((48 * Size.density).toInt())
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset { IntOffset(0, clampedY) }
                            .padding(end = 6.dp)
                            .size(minimizedSize.wDp, minimizedSize.hDp)
                            .clip(RoundedCornerShape(19.dp))
                            .background(Color(0xD91A1D24))
                            .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(19.dp))
                            .pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val (_, h) = getUsableScreenSizePx()
                                    val minY = (48 * Size.density).toInt()
                                    val maxY = (h - minimizedSize.hPx - (48 * Size.density).toInt()).coerceAtLeast(minY)
                                    switchButtonYPx = (switchButtonYPx + dragAmount.y.toInt()).coerceIn(minY, maxY)
                                }
                            }
                            .clickable { minimize() },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = "Switch to browser",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "网页",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // Floating restore pill when toolbar is hidden in immersive fullscreen
                if (isFullscreen && isToolbarHidden) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(bottom = 14.dp, end = 12.dp)
                            .clickable { isToolbarHidden = false },
                        shape = RoundedCornerShape(18.dp),
                        color = Color(0xCC1E1E24),
                        shadowElevation = 4.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowUp,
                                contentDescription = "Show toolbar",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "显示顶栏",
                                color = Color.White,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                // Resize handle only in FLOATING mode
                if (windowState == WindowState.FLOATING) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(30.dp)
                            .clip(RoundedCornerShape(topStart = 10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f))
                            .pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val (usableW, usableH) = getUsableScreenSizePx()
                                    floatingSize.wPx = (floatingSize.wPx + dragAmount.x.toInt())
                                        .coerceIn(320, usableW)
                                    floatingSize.hPx = (floatingSize.hPx + dragAmount.y.toInt())
                                        .coerceIn(240, usableH)
                                    updateWindowLayout()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DragHandle,
                            contentDescription = "Resize",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun WindowTitleBar(
        title: String,
        isFullscreen: Boolean,
        isFloating: Boolean,
        canGoBack: Boolean,
        showControls: Boolean,
        onBack: () -> Unit,
        onToggleControls: () -> Unit,
        onToggleFullscreen: () -> Unit,
        onMinimize: () -> Unit,
        onClose: () -> Unit,
        onDrag: (Int, Int) -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .pointerInput(isFloating) {
                    detectTapGestures(
                        onDoubleTap = { onToggleFullscreen() }
                    )
                }
                .pointerInput(isFloating) {
                    if (isFloating) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            onDrag(dragAmount.x.toInt(), dragAmount.y.toInt())
                        }
                    }
                }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (canGoBack) {
                ToolbarIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    onClick = onBack
                )
            }

            Text(
                text = title,
                modifier = Modifier
                    .padding(start = if (canGoBack) 2.dp else 8.dp, end = 4.dp)
                    .weight(1f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            ToolbarIconButton(
                icon = Icons.Rounded.Tune,
                contentDescription = "Controls",
                tint = if (showControls) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                onClick = onToggleControls
            )

            ToolbarIconButton(
                icon = if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                contentDescription = if (isFullscreen) "Exit Fullscreen" else "Fullscreen",
                onClick = onToggleFullscreen
            )

            ToolbarIconButton(
                icon = Icons.Rounded.SwapHoriz,
                contentDescription = "Switch to browser",
                onClick = onMinimize
            )

            ToolbarIconButton(
                icon = Icons.Rounded.Close,
                contentDescription = "Close",
                onClick = onClose
            )
        }
    }

    @Composable
    private fun QuickControlsStrip(
        currentState: WindowState,
        isFrontend: Boolean,
        scalePercent: Int,
        hideScreencast: Boolean,
        onSelectState: (WindowState) -> Unit,
        onZoomOut: () -> Unit,
        onZoomReset: () -> Unit,
        onZoomIn: () -> Unit,
        onToggleScreencast: () -> Unit,
        onReload: () -> Unit,
        onHideToolbar: () -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Mode selector chips
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ModeChip("浮窗", currentState == WindowState.FLOATING) {
                    onSelectState(WindowState.FLOATING)
                }
                ModeChip("半屏", currentState == WindowState.HALF_SCREEN) {
                    onSelectState(WindowState.HALF_SCREEN)
                }
                ModeChip("全屏", currentState == WindowState.FULLSCREEN) {
                    onSelectState(WindowState.FULLSCREEN)
                }
            }

            // Zoom & Actions
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isFrontend) {
                    ToolbarIconButton(
                        icon = Icons.Rounded.ZoomOut,
                        contentDescription = "Zoom out",
                        size = 26.dp,
                        onClick = onZoomOut
                    )
                    Text(
                        text = "$scalePercent%",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onZoomReset() }
                            .padding(horizontal = 3.dp, vertical = 2.dp)
                    )
                    ToolbarIconButton(
                        icon = Icons.Rounded.ZoomIn,
                        contentDescription = "Zoom in",
                        size = 26.dp,
                        onClick = onZoomIn
                    )
                    ToolbarIconButton(
                        icon = Icons.Rounded.PhoneAndroid,
                        contentDescription = "Toggle preview",
                        size = 26.dp,
                        tint = if (!hideScreencast) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                        },
                        onClick = onToggleScreencast
                    )
                    ToolbarIconButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "Reload",
                        size = 26.dp,
                        onClick = onReload
                    )
                }
                ToolbarIconButton(
                    icon = Icons.Rounded.VisibilityOff,
                    contentDescription = "Hide toolbar",
                    size = 26.dp,
                    onClick = onHideToolbar
                )
            }
        }
    }

    @Composable
    private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClick),
            shape = RoundedCornerShape(8.dp),
            color = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLowest
            }
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }

    @Composable
    private fun ToolbarIconButton(
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        contentDescription: String,
        size: Dp = 32.dp,
        tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
        onClick: () -> Unit
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun MinimizedWindow() {
        Box(
            modifier = Modifier
                .size(minimizedSize.wDp, minimizedSize.hDp)
                .clip(RoundedCornerShape(19.dp))
                .background(Color(0xE61565C0))
                .border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(19.dp))
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        minimizedPos.x += dragAmount.x.toInt()
                        minimizedPos.y += dragAmount.y.toInt()
                        switchButtonYPx = minimizedPos.y
                        updateWindowLayout()
                    }
                }
                .combinedClickable(
                    onClick = { restoreFromMinimized() },
                    onLongClick = { close() }
                ),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Code,
                    contentDescription = "Switch to DevTools",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "调试",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
