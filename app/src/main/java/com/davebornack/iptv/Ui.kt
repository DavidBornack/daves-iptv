package com.davebornack.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.border
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.aspectRatio
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import coil.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

// Palette: black base with a Plex-style yellow accent.
val AppBg = Color(0xFF0B0B0C)
val RailBg = Color(0xFF111112)
val CardBg = Color(0xFF1F1F21)
val CardFocus = Color(0xFF2A2A2D)
var accentColor by mutableStateOf(Color(0xFFFF4DA6))
val Accent: Color get() = accentColor

/** Theme choices shown in Settings. */
val THEMES = listOf(
    Triple("pink", "Pink", Color(0xFFFF4DA6)),
    Triple("yellow", "Plex yellow", Color(0xFFE5A00D)),
    Triple("blue", "Blue", Color(0xFF3FA2FF)),
    Triple("green", "Green", Color(0xFF3DDC84))
)
fun applyTheme(id: String) {
    accentColor = (THEMES.firstOrNull { it.first == id } ?: THEMES[0]).third
}
val TextPrimary = Color(0xFFF2F2F2)
val TextMuted = Color(0xFF9A9A9F)

@Composable
fun IptvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            background = AppBg,
            surface = CardBg,
            onBackground = TextPrimary,
            onSurface = TextPrimary
        ),
        content = content
    )
}

enum class Section(val label: String, val icon: ImageVector) {
    GUIDE("Guide", Icons.Filled.Menu),
    LIVE("Live TV", Icons.Filled.PlayArrow),
    SETTINGS("Settings", Icons.Filled.Settings)
}

/** Shared app state. Compose re-renders whenever one of these changes. */
class IptvState {
    var sources by mutableStateOf<List<Source>>(emptyList())
    var activeSource by mutableStateOf("")
    var sourceData by mutableStateOf<Map<String, SourceData>>(emptyMap())
    /** Channels and guide of the source currently open in the left menu. */
    val channels: List<Channel> get() = sourceData[activeSource]?.channels ?: emptyList()
    val guide: Map<String, List<Program>> get() = sourceData[activeSource]?.guide ?: emptyMap()
    var selected by mutableStateOf<Channel?>(null)
    /** Channel highlighted in the guide. The preview keeps playing [selected] until the user presses OK. */
    var focused by mutableStateOf<Channel?>(null)
    /** True while the guide is jumping to a row; focus moves then must not start playback. */
    var jumping by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
    var status by mutableStateOf("")
    var bufferPreset by mutableStateOf(1)
    var guideCategory by mutableStateOf("All")
    var engine by mutableStateOf("vlc")
    var favorites by mutableStateOf<Set<String>>(emptySet())
    var hidden by mutableStateOf<Set<String>>(emptySet())
    var hiddenGroups by mutableStateOf<Set<String>>(emptySet())
    var recent by mutableStateOf<List<String>>(emptyList())
    var searchOpen by mutableStateOf(false)
    var menuChannel by mutableStateOf<Channel?>(null)
    var menuGroup by mutableStateOf<String?>(null)
    /** 0 = off, then 30 / 60 / 90 minutes. */
    var sleepStep by mutableStateOf(0)
    var sleepAt by mutableStateOf(0L)
    var showStats by mutableStateOf(false)
    /** The small preview box can be highlighted with the remote; OK on it goes to full screen. */
    val previewFocus = androidx.compose.ui.focus.FocusRequester()
    var previewFocused by mutableStateOf(false)
    var openPreview: () -> Unit = {}
    /** Where the small preview slot currently is on screen; the single video surface is placed over it. */
    var previewRect by mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
}

/** Adds or removes a channel from the favorites list and saves it. */
fun toggleFavorite(ctx: android.content.Context, state: IptvState, ch: Channel) {
    val next = if (ch.name in state.favorites) state.favorites - ch.name else state.favorites + ch.name
    state.favorites = next
    Store.prefs(ctx).edit().putStringSet("favorites", next).apply()
}

data class Actions(
    val onRefresh: () -> Unit,
    val onPreview: (Channel) -> Unit,
    val onOpenFullscreen: (Channel) -> Unit,
    val onSaveSources: (List<Source>) -> Unit,
    val onBufferPreset: (Int) -> Unit,
    val onYouTube: () -> Unit,
    val onPlex: () -> Unit
)

fun programsFor(state: IptvState, ch: Channel): List<Program> =
    state.guide[ch.tvgId] ?: state.guide[ch.name] ?: emptyList()

fun nowAndNext(progs: List<Program>): Pair<Program?, Program?> {
    val now = System.currentTimeMillis()
    val cur = progs.firstOrNull { it.start <= now && it.stop > now }
    val next = progs.firstOrNull { it.start >= (cur?.stop ?: now) && it != cur }
    return cur to next
}

/** Formats times as 12-hour clock, in the Fire Stick's time zone, falling back to Eastern if that is unknown. */
fun fmt(ms: Long): String {
    val device = TimeZone.getDefault()
    val zone = if (device.id.isBlank() || device.id == "GMT" || device.id == "UTC") {
        TimeZone.getTimeZone("America/New_York")
    } else {
        device
    }
    return SimpleDateFormat("h:mm a", Locale.US).apply { timeZone = zone }.format(ms)
}

/** Renders "h:mm AM" with the AM/PM part in a smaller font than the digits. */
fun timeWithSmallAmPm(s: String, small: TextUnit): AnnotatedString = buildAnnotatedString {
    val i = s.lastIndexOf(' ')
    if (i < 0) {
        append(s)
    } else {
        append(s.substring(0, i))
        withStyle(SpanStyle(fontSize = small, color = Accent)) { append(" " + s.substring(i + 1)) }
    }
}

@Composable
fun AppScreen(state: IptvState, player: ExoPlayer, actions: Actions) {
    var section by remember { mutableStateOf(Section.GUIDE) }

    val railFocus = remember { FocusRequester() }
    var railFocused by remember { mutableStateOf(false) }

    val appContext = LocalContext.current
    remember { state.favorites = Store.prefs(appContext).getStringSet("favorites", emptySet())?.toSet() ?: emptySet(); true }
    remember { loadExtras(appContext, state); true }
    state.openPreview = { state.selected?.let { actions.onOpenFullscreen(it) } }
    LaunchedEffect(state.channels.size) {
        if (state.selected == null) {
            val n = Store.prefs(appContext).getString("last_channel", null)
            state.channels.firstOrNull { it.name == n }?.let { state.selected = it }
        }
    }
    LaunchedEffect(state.selected) {
        state.selected?.let { Store.prefs(appContext).edit().putString("last_channel", it.name).apply() }
    }
    LaunchedEffect(state.fullscreen, state.selected) {
        val c = state.selected
        if (state.fullscreen && c != null) markRecent(appContext, state, c)
    }
    var watched by remember { mutableStateOf<Channel?>(null) }
    var miniOpen by remember { mutableStateOf(false) }
    LaunchedEffect(state.fullscreen) { if (!state.fullscreen) miniOpen = false }
    var lastWatched by remember { mutableStateOf<Channel?>(null) }
    LaunchedEffect(state.fullscreen, state.selected) {
        val cur = state.selected
        if (state.fullscreen && cur != null && cur != watched) { lastWatched = watched; watched = cur }
    }
    remember { applyTheme(Store.prefs(appContext).getString("theme", "pink") ?: "pink"); true }
    DisposableEffect(Unit) {
        var c: android.content.Context? = appContext
        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        val act = c as? android.app.Activity
        act?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        val lock = try {
            (appContext.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
                .newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "DavesIPTV:playback")
                .also { it.setReferenceCounted(false); it.acquire() }
        } catch (e: Exception) { null }
        onDispose {
            act?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            try { if (lock?.isHeld == true) lock.release() } catch (e: Exception) {}
        }
    }
    LaunchedEffect(Unit) { state.engine = "vlc"; Store.prefs(appContext).edit().putString("engine", "vlc").apply() }
    val vlc = if (state.engine == "vlc") rememberVlcController(state) else null
    LaunchedEffect(state.sleepAt) {
        if (state.sleepAt > 0L) {
            while (System.currentTimeMillis() < state.sleepAt) delay(1000)
            if (state.sleepAt > 0L) {
                state.fullscreen = false
                vlc?.pause()
                state.sleepAt = 0L
                state.sleepStep = 0
                state.status = "Sleep timer ended - playback paused"
            }
        }
    }
    LaunchedEffect(state.selected?.url, state.engine) {
        val url = state.selected?.url
        if (vlc != null) {
            player.pause()
            if (url != null) vlc.play(url)
        }
    }

    BackHandler(enabled = state.fullscreen) { state.fullscreen = false }
    // From the guide or any screen, Back first moves focus to the left menu; Back again exits.
    BackHandler(enabled = !state.fullscreen && !railFocused) { railFocus.requestFocus() }

    CompositionLocalProvider(LocalVlc provides vlc, LocalAppState provides state) {
    Box(Modifier.fillMaxSize()) {
    Row(
        Modifier
            .fillMaxSize()
            .background(AppBg)
            .background(
                Brush.radialGradient(
                    colors = listOf(Accent.copy(alpha = 0.14f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(1500f, 0f),
                    radius = 1300f
                )
            )
    ) {
        Rail(
            selected = section,
            sources = state.sources,
            activeSource = state.activeSource,
            onSelectSource = { id ->
                state.activeSource = id
                state.guideCategory = "All"
                section = Section.GUIDE
            },
            onSelect = { section = it },
            onUpdate = actions.onRefresh,
            onYouTube = actions.onYouTube,
            onPlex = actions.onPlex,
            focusRequester = railFocus,
            onFocusChange = { railFocused = it },
            rightTarget = if (state.previewRect != null && state.selected != null && !state.fullscreen) state.previewFocus else null
        )
        Box(Modifier.weight(1f).fillMaxHeight().padding(21.dp)) {
            if (state.sources.isEmpty() && section == Section.GUIDE) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No sources yet", color = TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("Open Settings in the left menu and choose Add source to enter your playlist and guide URLs.", color = TextMuted, fontSize = 15.sp)
                }
            } else when (section) {
                Section.LIVE -> LiveScreen(state, player, actions)
                Section.GUIDE -> GuideScreen(state, player, actions)
                Section.SETTINGS -> SettingsScreen(state, actions)
            }
        }
    }
    if (vlc != null) {
        // One video surface for the whole app: it is resized between the preview slot and full screen,
        // never torn down and re-attached, which is what made video go black before.
        val rect = state.previewRect
        val dens = LocalDensity.current
        val videoMod = when {
            state.fullscreen -> Modifier.fillMaxSize().background(Color.Black)
            rect != null -> Modifier
                .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                .size(with(dens) { rect.width.toDp() }, with(dens) { rect.height.toDp() })
                .then(if (state.previewFocused) Modifier.border(3.dp, Accent) else Modifier)
            // Parked off screen at a small valid size: a zero-size surface would be destroyed.
            else -> Modifier.offset { IntOffset(-400, -400) }.size(32.dp, 18.dp)
        }
        Box(videoMod) { VlcSurface(vlc, active = true, modifier = Modifier.fillMaxSize()) }
    }
    if (!state.fullscreen) {
        if (state.searchOpen) SearchDialog(state, actions) { state.searchOpen = false }
        state.menuChannel?.let { ch -> ChannelMenu(state, ch, appContext) { state.menuChannel = null } }
        state.menuGroup?.let { g -> GroupMenu(state, g, appContext) { state.menuGroup = null } }
    }
    if (state.fullscreen) {
        Box(Modifier.fillMaxSize()) {
            if (vlc != null) {
                val cur = state.selected
                var tick by remember { mutableStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) { while (true) { delay(30_000); tick = System.currentTimeMillis() } }
                val nowProg = cur?.let { c ->
                    (state.guide[c.tvgId] ?: state.guide[c.name] ?: emptyList())
                        .firstOrNull { it.start <= tick && it.stop > tick }
                }
                FullscreenControls(
                    vlc, cur?.name ?: "", cur?.group ?: "",
                    programTitle = nowProg?.title ?: "",
                    programTime = nowProg?.let { fmt(it.start) + " - " + fmt(it.stop) } ?: "",
                    isFavorite = cur != null && cur.name in state.favorites,
                    onToggleFavorite = { if (cur != null) toggleFavorite(appContext, state, cur) },
                    hasLast = lastWatched != null,
                    onLast = { lastWatched?.let { actions.onOpenFullscreen(it) } },
                    suspended = miniOpen,
                    onOpenMini = { miniOpen = true }
                ) { state.fullscreen = false }
                if (miniOpen) MiniGuide(state, actions) { miniOpen = false }
                if (state.showStats) StatsOverlay(vlc, Modifier.align(Alignment.TopStart).padding(16.dp))
            }
        }
    }
    }
    }
}

/** Icon rail that collapses to icons and widens to show labels while any item has focus. */
@Composable
fun Rail(
    selected: Section,
    sources: List<Source>,
    activeSource: String,
    onSelectSource: (String) -> Unit,
    onSelect: (Section) -> Unit,
    onUpdate: () -> Unit,
    onYouTube: () -> Unit,
    onPlex: () -> Unit,
    focusRequester: FocusRequester,
    onFocusChange: (Boolean) -> Unit,
    rightTarget: FocusRequester? = null
) {
    var focused by remember { mutableStateOf(false) }
    val width by animateDpAsState(if (focused) 165.dp else 66.dp, label = "rail")

    Column(
        Modifier
            .fillMaxHeight()
            .width(width)
            .background(RailBg)
            .padding(vertical = 24.dp, horizontal = 9.dp)
            .onFocusChanged {
                focused = it.hasFocus
                onFocusChange(it.hasFocus)
            }
            .focusRequester(focusRequester)
            .focusProperties { if (rightTarget != null) right = rightTarget }
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        sources.forEach { source ->
            RailItem(
                label = source.name,
                icon = Icons.Filled.Menu,
                isSelected = selected == Section.GUIDE && source.id == activeSource,
                expanded = focused
            ) { onSelectSource(source.id) }
        }
        Section.entries.filter { it != Section.GUIDE }.forEach { s ->
            RailItem(label = s.label, icon = s.icon, isSelected = s == selected, expanded = focused) { onSelect(s) }
        }
        Surface(
            onClick = onUpdate,
            modifier = Modifier.fillMaxWidth().height(42.dp),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = FocusFill
            ),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White))),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f)
        ) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(imageVector = Icons.Filled.Refresh, contentDescription = "Update now", tint = TextPrimary)
                if (focused) {
                    Spacer(Modifier.width(10.dp))
                    Text("Update now", color = TextPrimary, fontSize = 13.sp)
                }
            }
        }
        Surface(
            onClick = onYouTube,
            modifier = Modifier.fillMaxWidth().height(42.dp),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = FocusFill
            ),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White))),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f)
        ) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(imageVector = Icons.Filled.PlayArrow, contentDescription = "YouTube", tint = Accent)
                if (focused) {
                    Spacer(Modifier.width(10.dp))
                    Text("YouTube", color = TextPrimary, fontSize = 13.sp)
                }
            }
        }
        Surface(
            onClick = onPlex,
            modifier = Modifier.fillMaxWidth().height(42.dp),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = FocusFill
            ),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White))),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f)
        ) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(imageVector = Icons.Filled.Star, contentDescription = "Plex", tint = Accent)
                if (focused) {
                    Spacer(Modifier.width(10.dp))
                    Text("Plex", color = TextPrimary, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
fun RailItem(label: String, icon: ImageVector, isSelected: Boolean, expanded: Boolean, onClick: () -> Unit) {
    var itemFocused by remember { mutableStateOf(false) }
    val itemColor = if (itemFocused) Color.White else if (isSelected) Accent else TextPrimary
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(42.dp).onFocusChanged { itemFocused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSelected) CardBg else Color.Transparent,
            focusedContainerColor = FocusFill
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f)
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = itemColor)
            if (expanded) {
                Spacer(Modifier.width(10.5.dp))
                Text(label, color = itemColor, fontSize = 13.5.sp, maxLines = 1, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable
fun PlayerSurface(player: ExoPlayer, modifier: Modifier, fullscreen: Boolean = false) {
    val vlcController = LocalVlc.current
    val appState = LocalAppState.current
    if (vlcController != null && appState != null && appState.engine == "vlc") {
        VlcSurface(vlcController, active = fullscreen == appState.fullscreen, modifier = modifier)
        return
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx -> PlayerView(ctx).apply { useController = false } },
        update = { it.player = player }
    )
}

@Composable
fun TvButton(text: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = CardBg, focusedContainerColor = CardFocus),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Accent))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f)
    ) {
        Box(Modifier.padding(horizontal = 18.dp, vertical = 10.5.dp)) {
            Text(text, color = TextPrimary, fontSize = 13.5.sp)
        }
    }
}

@Composable
fun Hero(state: IptvState, player: ExoPlayer, modifier: Modifier) {
    val ch = state.selected
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        VideoSlot(state, Modifier.fillMaxHeight().aspectRatio(16f / 9f))
        Column(Modifier.padding(start = 24.dp)) {
            Text(
                ch?.name ?: "Choose a channel",
                color = TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            if (ch != null) {
                val (cur, next) = nowAndNext(programsFor(state, ch))
                Text(
                    cur?.let { "NOW  ${fmt(it.start)}  ${it.title}" } ?: "No program information",
                    color = TextPrimary,
                    fontSize = 13.5.sp
                )
                next?.let {
                    Text("NEXT  ${fmt(it.start)}  ${it.title}", color = TextMuted, fontSize = 12.sp)
                }
            }
        }
    }
}

/** Empty space that reports its position; the app's one video surface is drawn over it. */
@Composable
fun VideoSlot(state: IptvState, modifier: Modifier) {
    // Invisible focus target under the video; the highlight ring is drawn on the video itself.
    Surface(
        onClick = { state.openPreview() },
        modifier = modifier
            .focusRequester(state.previewFocus)
            .onFocusChanged { state.previewFocused = it.isFocused }
            .onGloballyPositioned { state.previewRect = it.boundsInRoot() },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(4.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f)
    ) {}
    DisposableEffect(Unit) { onDispose { state.previewRect = null; state.previewFocused = false } }
}

@Composable
fun ChannelCard(ch: Channel, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.width(CHANNEL_COL.dp).height(ROW_HEIGHT.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = CardBg, focusedContainerColor = CardFocus),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Accent))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f)
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(model = ch.logo, contentDescription = ch.name, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                ch.name,
                color = TextPrimary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun LiveScreen(state: IptvState, player: ExoPlayer, actions: Actions) {
    val groups = state.channels.groupBy { it.group }
    Column(Modifier.fillMaxSize()) {
        Hero(state, player, Modifier.fillMaxWidth().height(240.dp))
        Spacer(Modifier.height(15.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Channels", color = TextPrimary, fontSize = 16.5.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            TvButton("Update now", actions.onRefresh)
        }
        Text(state.status, color = TextMuted, fontSize = 10.sp)
        Spacer(Modifier.height(9.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(groups.entries.toList()) { entry ->
                Column(Modifier.padding(bottom = 15.dp)) {
                    Text(entry.key, color = TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(7.5.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(entry.value) { ch ->
                            ChannelCard(ch) { actions.onOpenFullscreen(ch) }
                        }
                    }
                }
            }
        }
    }
}

private const val MINUTE_DP = 3f        // width of one minute on the timeline
private const val CHANNEL_COL = 153      // width of the fixed channel column
private const val ROW_HEIGHT = 40        // height of one channel row
/** Solid fill for whatever currently has the remote's cursor. */
val FocusFill = Color(0xFF2F7DE1)

private const val WINDOW_MINUTES = 360   // timeline length: six hours

@Composable
fun GuideScreen(state: IptvState, player: ExoPlayer, actions: Actions) {
    val now = System.currentTimeMillis()
    val windowStart = now / 1_800_000L * 1_800_000L
    val windowEnd = windowStart + WINDOW_MINUTES * 60_000L
    val minuteDp = MINUTE_DP
    // Same channel column width for every guide.
    val channelCol = 225
    val timelineWidth = (WINDOW_MINUTES * minuteDp).dp
    val scroll = rememberScrollState()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val playingFocus = remember { FocusRequester() }
    val cur = state.focused ?: state.selected
    val curNow = cur?.let { nowAndNext(programsFor(state, it)).first }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            VideoSlot(state, Modifier.width(270.dp).height(152.dp))
            Spacer(Modifier.width(18.dp))
            Column {
                state.selected?.let {
                    Text("Now playing: ${it.name}", color = TextMuted, fontSize = 11.sp, maxLines = 1)
                }
                Text(
                    cur?.name ?: "Move focus to a channel",
                    color = TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    curNow?.title ?: "No program information",
                    color = Accent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (curNow != null) {
                    Text("${fmt(curNow.start)} - ${fmt(curNow.stop)}", color = TextMuted, fontSize = 12.sp)
                    if (curNow.desc.isNotBlank()) {
                        Text(
                            curNow.desc,
                            color = TextPrimary.copy(alpha = 0.8f),
                            fontSize = 12.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(520.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            val clock by produceState(fmt(System.currentTimeMillis())) {
                while (true) {
                    value = fmt(System.currentTimeMillis())
                    delay(1_000)
                }
            }
            Text(
                timeWithSmallAmPm(clock, 14.sp),
                color = TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.align(Alignment.Top)
            )
        }
        Text(state.status, color = TextMuted, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))

        // Category chips built from the playlist's groups.
        val categories = listOf("All") +
            (if (state.recent.isNotEmpty()) listOf("Recent") else emptyList()) +
            (if (state.favorites.isNotEmpty()) listOf("\u2605 Favorites") else emptyList()) +
            state.channels.map { it.group }.filter { it !in state.hiddenGroups }.distinct().sorted()
        LaunchedEffect(categories) { if (state.guideCategory !in categories) state.guideCategory = "All" }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 5.dp)
        ) {
            item { CategoryChip("Search", selected = false) { state.searchOpen = true } }
            items(categories) { cat ->
                val builtIn = cat == "All" || cat == "Recent" || cat == "\u2605 Favorites"
                CategoryChip(
                    cat,
                    selected = cat == state.guideCategory,
                    onLongClick = if (builtIn) null else ({ state.menuGroup = cat })
                ) { state.guideCategory = cat }
            }
        }
        Spacer(Modifier.height(8.dp))
        val allowed = visibleChannels(state)
        val shown = when (state.guideCategory) {
            "All" -> allowed
            "Recent" -> state.recent.mapNotNull { n -> allowed.firstOrNull { it.name == n } }
            "\u2605 Favorites" -> allowed.filter { it.name in state.favorites }
            else -> allowed.filter { it.group == state.guideCategory }
        }

        // Jumping around a long list: Back goes to the top first; Rewind / Fast-forward move a page at a time.
        val jumpScope = rememberCoroutineScope()
        val jumpFocus = remember { FocusRequester() }
        var jumpIdx by remember { mutableStateOf(-1) }
        fun jumpTo(target: Int) {
            if (shown.isEmpty()) return
            val t = target.coerceIn(0, shown.lastIndex)
            jumpScope.launch {
                state.jumping = true
                listState.scrollToItem(t)
                jumpIdx = t
                delay(120)
                try { jumpFocus.requestFocus() } catch (e: Exception) { }
                delay(250)
                jumpIdx = -1
                state.jumping = false
            }
        }
        fun focusedIndex(): Int {
            val f = state.focused
            val i = if (f != null) shown.indexOf(f) else -1
            return if (i >= 0) i else listState.firstVisibleItemIndex
        }
        var backEaten by remember { mutableStateOf(false) }

        // When leaving fullscreen, put focus back on the channel that is playing.
        var wasFullscreen by remember { mutableStateOf(state.fullscreen) }
        LaunchedEffect(state.fullscreen) {
            if (wasFullscreen && !state.fullscreen) {
                val idx = shown.indexOfFirst { it == state.selected }
                if (idx >= 0) {
                    listState.scrollToItem(idx)
                    delay(150)
                    try { playingFocus.requestFocus() } catch (e: Exception) { }
                }
            }
            wasFullscreen = state.fullscreen
        }

        // Time header. It scrolls together with the program rows below.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width((channelCol + 8).dp))
            Box(Modifier.weight(1f).horizontalScroll(scroll)) {
                Box(Modifier.width(timelineWidth).height(24.dp)) {
                    // Small dot in the time header marking the current time.
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .offset(x = ((now - windowStart) / 60_000f * minuteDp - 3f).dp)
                            .size(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Accent.copy(alpha = 0.8f))
                    )
                    for (i in 0..(WINDOW_MINUTES / 30)) {
                        Text(
                            fmt(windowStart + i * 1_800_000L),
                            color = TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.offset(x = (i * 30 * minuteDp).dp)
                        )
                    }
                }
            }
        }

        LazyColumn(
            Modifier.fillMaxSize().onPreviewKeyEvent { ev ->
                when (ev.key) {
                    Key.Back -> {
                        if (ev.type == KeyEventType.KeyDown && !state.fullscreen && focusedIndex() > 0) {
                            backEaten = true
                            jumpTo(0)
                            true
                        } else if (ev.type == KeyEventType.KeyUp && backEaten) {
                            backEaten = false
                            true
                        } else false
                    }
                    Key.MediaRewind, Key.MediaFastForward, Key.PageUp, Key.PageDown -> {
                        if (ev.type == KeyEventType.KeyDown && !state.fullscreen) {
                            val page = maxOf(4, listState.layoutInfo.visibleItemsInfo.size - 1)
                            val up = ev.key == Key.MediaRewind || ev.key == Key.PageUp
                            jumpTo(focusedIndex() + if (up) -page else page)
                        }
                        ev.type == KeyEventType.KeyDown || ev.type == KeyEventType.KeyUp
                    }
                    else -> false
                }
            },
            state = listState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, top = 4.dp, bottom = 4.dp)
        ) {
            itemsIndexed(shown) { idx, ch ->
                Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChannelTile(ch, actions, channelCol, state, state.channels.indexOf(ch) + 1, if (idx == jumpIdx) jumpFocus else if (ch == state.selected) playingFocus else null)
                    Box(Modifier.weight(1f).horizontalScroll(scroll)) {
                        Box(Modifier.width(timelineWidth).height(ROW_HEIGHT.dp)) {
                            programsFor(state, ch).forEach { p ->
                                val s = maxOf(p.start, windowStart)
                                val e = minOf(p.stop, windowEnd)
                                if (e > s) {
                                    ProgramTile(
                                        ch = ch,
                                        program = p,
                                        left = (s - windowStart) / 60_000f * minuteDp,
                                        width = (e - s) / 60_000f * minuteDp,
                                        isCurrent = p.start <= now && p.stop > now,
                                        actions = actions
                                    )
                                }
                            }
                            Box(
                                Modifier
                                    .offset(x = ((now - windowStart) / 60_000f * minuteDp).dp)
                                    .width(2.dp)
                                    .fillMaxHeight()
                                    .background(Accent.copy(alpha = 0.7f))
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CategoryChip(label: String, selected: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    var chipFocused by remember { mutableStateOf(false) }
    // Selected = where you are (tinted chip, blue bold text). Focused = where the cursor is (solid blue, white outline).
    val tint = androidx.compose.ui.graphics.lerp(CardBg, Accent, 0.18f)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier.onFocusChanged { chipFocused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) tint else CardBg,
            focusedContainerColor = FocusFill
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border(BorderStroke(3.dp, Color.White))
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f)
    ) {
        Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(
                label,
                color = if (chipFocused) Color.White else if (selected) Accent else TextPrimary,
                fontSize = 12.sp,
                fontWeight = if (selected || chipFocused) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1
            )
        }
    }
}

@Composable
fun ChannelTile(ch: Channel, actions: Actions, width: Int = CHANNEL_COL, state: IptvState? = null, number: Int = 0, focusRequester: FocusRequester? = null) {
    val tileCtx = LocalContext.current
    val focusState = LocalAppState.current
    Surface(
        onClick = { actions.onOpenFullscreen(ch) },
        onLongClick = { if (state != null) state.menuChannel = ch },
        modifier = Modifier
            .width(width.dp)
            .height(ROW_HEIGHT.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged {
                if (it.isFocused) {
                    focusState?.focused = ch
                    if (focusState?.selected == null && focusState?.jumping != true) actions.onPreview(ch)
                }
            },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = CardBg, focusedContainerColor = CardFocus),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Accent))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f)
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (number > 0) {
                Text("$number", color = TextMuted, fontSize = 11.sp, maxLines = 1, modifier = Modifier.width(26.dp))
            }
            AsyncImage(model = ch.logo, contentDescription = ch.name, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                ch.name,
                color = TextPrimary,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (state != null && ch.name in state.favorites) {
                Icon(Icons.Filled.Favorite, contentDescription = "Favorite", tint = Accent, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
fun ProgramTile(
    ch: Channel,
    program: Program,
    left: Float,
    width: Float,
    isCurrent: Boolean,
    actions: Actions
) {
    val focusState = LocalAppState.current
    Surface(
        onClick = { actions.onOpenFullscreen(ch) },
        modifier = Modifier
            .offset(x = left.dp)
            .width((width - 3f).dp)
            .height(ROW_HEIGHT.dp)
            .onFocusChanged {
                if (it.isFocused) {
                    focusState?.focused = ch
                    if (focusState?.selected == null && focusState?.jumping != true) actions.onPreview(ch)
                }
            },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isCurrent) Color(0xFF3A3A40) else CardBg,
            focusedContainerColor = if (isCurrent) Color(0xFF4A4A52) else CardFocus
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Accent))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f)
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
            Text(
                program.title,
                color = TextPrimary,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun UrlField(title: String, value: String, placeholder: String, onChange: (String) -> Unit) {
    Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    // Shown as a plain row so moving through the list never opens the keyboard; OK on a row starts editing.
    var editing by remember { mutableStateOf(false) }
    var refocus by remember { mutableStateOf(false) }
    var hadFocus by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    val rowFocus = remember { FocusRequester() }
    if (editing) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            placeholder = { Text(placeholder, color = TextMuted) },
            textStyle = TextStyle(color = TextPrimary, fontSize = 14.sp),
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { editing = false; refocus = true }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(fieldFocus)
                .onFocusChanged {
                    if (it.isFocused) hadFocus = true
                    else if (hadFocus) { hadFocus = false; editing = false }
                }
        )
        LaunchedEffect(Unit) { fieldFocus.requestFocus() }
    } else {
        Surface(
            onClick = { editing = true },
            modifier = Modifier.fillMaxWidth().focusRequester(rowFocus),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
            colors = ClickableSurfaceDefaults.colors(containerColor = CardBg, focusedContainerColor = CardFocus),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Accent))),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f)
        ) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp)) {
                Text(
                    if (value.isBlank()) placeholder else value,
                    color = if (value.isBlank()) TextMuted else TextPrimary,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        LaunchedEffect(refocus) {
            if (refocus) {
                refocus = false
                try { rowFocus.requestFocus() } catch (e: Exception) { }
            }
        }
    }
}

@Composable
fun SettingsScreen(state: IptvState, actions: Actions) {
    val edited = remember(state.sources) { mutableStateListOf<Source>().apply { addAll(state.sources) } }
    fun change(id: String, transform: (Source) -> Source) {
        val i = edited.indexOfFirst { it.id == id }
        if (i >= 0) edited[i] = transform(edited[i])
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings", color = TextPrimary, fontSize = 19.5.sp, fontWeight = FontWeight.Bold)
        edited.toList().forEach { s ->
            key(s.id) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Source", color = TextMuted, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        TvButton("Remove") { edited.removeAll { it.id == s.id } }
                    }
                    UrlField("Name (shown in the menu)", s.name, "Main") { v -> change(s.id) { it.copy(name = v) } }
                    UrlField("Playlist URL (M3U)", s.playlistUrl, "https://...") { v -> change(s.id) { it.copy(playlistUrl = v) } }
                    UrlField("Guide URL (XMLTV, optional)", s.epgUrl, "https://...") { v -> change(s.id) { it.copy(epgUrl = v) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Auto-update:", color = TextMuted, fontSize = 13.sp)
                        listOf(30 to "30 min", 60 to "1 hour", 180 to "3 hours").forEach { (minutes, label) ->
                            TvButton(if (s.refreshMinutes == minutes) "\u2713 $label" else label) {
                                change(s.id) { it.copy(refreshMinutes = minutes) }
                            }
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("Add source") { edited.add(Source("s${System.currentTimeMillis()}", "New", "", "")) }
            TvButton("Save and update") { actions.onSaveSources(edited.toList()) }
        }
        Spacer(Modifier.height(8.dp))
        val settingsContext = LocalContext.current
        val retryPrefs = remember { Store.prefs(settingsContext) }
        var retryCount by remember { mutableStateOf(retryPrefs.getInt("retry_count", 10)) }
        var retryDelay by remember { mutableStateOf(retryPrefs.getInt("retry_delay", 2)) }
        Text("Connection retries", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(
            "When a stream drops, the app tries again automatically. Changes apply right away.",
            color = TextMuted,
            fontSize = 12.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Retries:", color = TextMuted, fontSize = 13.sp)
            listOf(0 to "Off", 5 to "5", 10 to "10", 20 to "20", 50 to "50").forEach { (n, label) ->
                TvButton(if (retryCount == n) "\u2713 $label" else label) {
                    retryCount = n
                    retryPrefs.edit().putInt("retry_count", n).apply()
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Wait between tries:", color = TextMuted, fontSize = 13.sp)
            listOf(1 to "1 sec", 2 to "2 sec", 3 to "3 sec", 5 to "5 sec", 10 to "10 sec").forEach { (sec, label) ->
                TvButton(if (retryDelay == sec) "\u2713 $label" else label) {
                    retryDelay = sec
                    retryPrefs.edit().putInt("retry_delay", sec).apply()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        var vlcCache by remember { mutableStateOf(retryPrefs.getInt("vlc_cache_ms", 5000)) }
        val hideCtx = LocalContext.current
        Text("Hidden channels", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${state.hidden.size} channels and ${state.hiddenGroups.size} categories hidden. Long-press a channel or category in the guide to hide it.",
                color = TextMuted,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            TvButton("Show all") { unhideAll(hideCtx, state) }
        }
        Spacer(Modifier.height(8.dp))
        Text("Theme", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        var theme by remember { mutableStateOf(retryPrefs.getString("theme", "pink") ?: "pink") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Accent color:", color = TextMuted, fontSize = 13.sp)
            THEMES.forEach { (id, label, _) ->
                TvButton(if (theme == id) "\u2713 $label" else label) {
                    theme = id
                    retryPrefs.edit().putString("theme", id).apply()
                    applyTheme(id)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Player (VLC)", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("VLC network cache:", color = TextMuted, fontSize = 13.sp)
            listOf(1500 to "1.5 s", 3000 to "3 s", 5000 to "5 s", 8000 to "8 s", 12000 to "12 s").forEach { (ms, label) ->
                TvButton(if (vlcCache == ms) "\u2713 $label" else label) {
                    vlcCache = ms
                    retryPrefs.edit().putInt("vlc_cache_ms", ms).apply()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Playback buffer", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(
            "Larger buffers reduce stuttering on weak connections but slow channel changes. Applies the next time the app opens.",
            color = TextMuted,
            fontSize = 12.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("Low latency", "Balanced", "Large").forEachIndexed { i, label ->
                TvButton(if (state.bufferPreset == i) "\u2713 $label" else label) { actions.onBufferPreset(i) }
            }
        }
    }
}


/** YouTube-style full-screen overlay: nothing on screen until a remote button is pressed, then a slim bar fades in. */
@Composable
fun FullscreenControls(
    vlc: VlcController, title: String, subtitle: String,
    programTitle: String, programTime: String,
    isFavorite: Boolean, onToggleFavorite: () -> Unit,
    hasLast: Boolean, onLast: () -> Unit,
    suspended: Boolean = false, onOpenMini: () -> Unit = {},
    onExit: () -> Unit
) {
    var show by remember { mutableStateOf(false) }
    var gearOpen by remember { mutableStateOf(false) }
    var bump by remember { mutableStateOf(0) }
    var audio by remember { mutableStateOf("") }
    var subs by remember { mutableStateOf("") }
    var quality by remember { mutableStateOf("") }
    var aspect by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(note) { if (note.isNotEmpty()) { delay(3000); note = "" } }
    fun seek(ms: Long) { note = vlc.seekBy(ms) }
    val boxFocus = remember { FocusRequester() }
    val firstButton = remember { FocusRequester() }

    LaunchedEffect(show, bump) {
        if (show) {
            delay(if (gearOpen) 10000 else 5000)
            gearOpen = false
            show = false
        }
    }
    LaunchedEffect(show, suspended) {
        if (suspended) return@LaunchedEffect
        if (show) { try { firstButton.requestFocus() } catch (e: Exception) {} }
        else { try { boxFocus.requestFocus() } catch (e: Exception) {} }
    }

    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(boxFocus)
            .focusable()
            .onKeyEvent { ev ->
                // Back is never swallowed here, so one press always leaves full screen.
                if (ev.key == Key.Back || ev.key == Key.Escape || suspended) false
                else if (ev.key == Key.MediaRewind || ev.key == Key.MediaFastForward) {
                    if (ev.type == KeyEventType.KeyDown) {
                        seek(if (ev.key == Key.MediaRewind) -10_000L else 10_000L)
                        show = true; bump++
                    }
                    true
                }
                else if (ev.type == KeyEventType.KeyDown && !show &&
                    (ev.key == Key.DirectionUp || ev.key == Key.DirectionDown)) { onOpenMini(); true }
                else if (ev.type == KeyEventType.KeyDown && !show) { show = true; bump++; true }
                else false
            }
    ) {
        if (show && !suspended) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                    .padding(start = 48.dp, end = 48.dp, top = 56.dp, bottom = 28.dp)
            ) {
                Column(Modifier.align(Alignment.BottomStart), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFE53935)))
                        Text("LIVE", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        if (programTitle.isNotEmpty()) programTitle else title,
                        color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    if (programTitle.isNotEmpty()) {
                        Text("$title  \u00B7  $programTime", color = TextMuted, fontSize = 13.sp)
                    } else if (subtitle.isNotEmpty()) {
                        Text(subtitle, color = TextMuted, fontSize = 13.sp)
                    }
                }
                Column(Modifier.align(Alignment.BottomEnd), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (note.isNotEmpty()) {
                        Text(note, color = TextPrimary, fontSize = 13.sp)
                    }
                    if (vlc.behindLive) {
                        Text("Replay - press 10 \u25B6 to catch up to live", color = Accent, fontSize = 13.sp)
                    }
                    if (gearOpen) {
                        Column(
                            Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xF2111113)).padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TvButton(if (audio.isEmpty()) "Audio track" else audio) { audio = vlc.cycleAudio(); bump++ }
                            TvButton(if (subs.isEmpty()) "Subtitles" else subs) { subs = vlc.cycleSubtitles(); bump++ }
                            TvButton(if (quality.isEmpty()) "Quality" else quality) { quality = vlc.cycleQuality(); bump++ }
                            TvButton(if (aspect.isEmpty()) "Aspect ratio" else aspect) { aspect = vlc.cycleAspect(); bump++ }
                            val st = LocalAppState.current
                            if (st != null) {
                                val mins = listOf(0, 30, 60, 90)
                                TvButton(if (st.sleepStep == 0) "Sleep timer: Off" else "Sleep timer: ${mins[st.sleepStep]} min") {
                                    st.sleepStep = (st.sleepStep + 1) % mins.size
                                    st.sleepAt = if (st.sleepStep == 0) 0L else System.currentTimeMillis() + mins[st.sleepStep] * 60_000L
                                    bump++
                                }
                                TvButton("Stats: " + if (st.showStats) "On" else "Off") { st.showStats = !st.showStats; bump++ }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.focusRequester(firstButton)) {
                            RoundIcon({ vlc.togglePause(); bump++ }) {
                                if (vlc.paused) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = "Play", tint = TextPrimary, modifier = Modifier.size(26.dp))
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Box(Modifier.width(6.dp).height(20.dp).background(TextPrimary))
                                        Box(Modifier.width(6.dp).height(20.dp).background(TextPrimary))
                                    }
                                }
                            }
                        }
                        RoundIcon({ seek(-10_000L); bump++ }) {
                            Text("\u25C0 10", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        RoundIcon({ seek(10_000L); bump++ }) {
                            Text("10 \u25B6", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        if (hasLast) {
                            RoundIcon({ onLast(); bump++ }) {
                                Text("\u21BA", color = TextPrimary, fontSize = 24.sp)
                            }
                        }
                        RoundIcon({ onToggleFavorite(); bump++ }) {
                            Icon(
                                Icons.Filled.Star, contentDescription = "Favorite",
                                tint = if (isFavorite) Color(0xFFFFD54F) else TextPrimary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        RoundIcon({ gearOpen = !gearOpen; bump++ }) {
                            Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = TextPrimary, modifier = Modifier.size(24.dp))
                        }
                        RoundIcon({ onExit() }) {
                            Text("\u2715", color = TextPrimary, fontSize = 20.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoundIcon(onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0x66FFFFFF), focusedContainerColor = Accent),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f)
    ) {
        Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) { content() }
    }
}


/** YouTube TV-style channel strip over the video: browse channels and switch without leaving full screen. */
@Composable
fun MiniGuide(state: IptvState, actions: Actions, onClose: () -> Unit) {
    BackHandler { onClose() }
    val channels = state.channels
    val curIdx = channels.indexOfFirst { it.url == state.selected?.url }.coerceAtLeast(0)
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val focus = remember { FocusRequester() }
    var bump by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        listState.scrollToItem((curIdx - 1).coerceAtLeast(0))
        delay(80)
        try { focus.requestFocus() } catch (e: Exception) {}
    }
    LaunchedEffect(bump) {
        delay(8000)
        onClose()
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF0000000))))
                .padding(top = 48.dp, bottom = 24.dp)
        ) {
            Text(
                "Channels",
                color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 48.dp, bottom = 10.dp)
            )
            LazyRow(
                state = listState,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(channels) { i, ch ->
                    val now = nowAndNext(programsFor(state, ch)).first
                    Surface(
                        onClick = { actions.onOpenFullscreen(ch); onClose() },
                        modifier = Modifier
                            .width(230.dp)
                            .height(92.dp)
                            .then(if (i == curIdx) Modifier.focusRequester(focus) else Modifier)
                            .onFocusChanged { if (it.isFocused) bump++ },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (i == curIdx) CardFocus else CardBg,
                            focusedContainerColor = CardFocus
                        ),
                        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White))),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f)
                    ) {
                        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AsyncImage(model = ch.logo, contentDescription = ch.name, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    ch.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                )
                                if (i == curIdx) Box(Modifier.size(8.dp).clip(CircleShape).background(Accent))
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                now?.title ?: "No program information",
                                color = TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            if (now != null) Text(fmt(now.start) + " - " + fmt(now.stop), color = TextMuted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}
