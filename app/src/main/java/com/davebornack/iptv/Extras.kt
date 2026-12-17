package com.davebornack.iptv

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

private fun saveSet(ctx: Context, key: String, v: Set<String>) {
    Store.prefs(ctx).edit().putStringSet(key, v).apply()
}

/** Channels that are not hidden, either by name or by category. */
fun visibleChannels(state: IptvState): List<Channel> =
    state.channels.filter { it.name !in state.hidden && it.group !in state.hiddenGroups }

fun toggleHiddenChannel(ctx: Context, state: IptvState, ch: Channel) {
    val next = if (ch.name in state.hidden) state.hidden - ch.name else state.hidden + ch.name
    state.hidden = next
    saveSet(ctx, "hidden", next)
}

fun toggleHiddenGroup(ctx: Context, state: IptvState, group: String) {
    val next = if (group in state.hiddenGroups) state.hiddenGroups - group else state.hiddenGroups + group
    state.hiddenGroups = next
    saveSet(ctx, "hidden_groups", next)
}

fun unhideAll(ctx: Context, state: IptvState) {
    state.hidden = emptySet()
    state.hiddenGroups = emptySet()
    saveSet(ctx, "hidden", emptySet())
    saveSet(ctx, "hidden_groups", emptySet())
}

fun markRecent(ctx: Context, state: IptvState, ch: Channel) {
    if (state.recent.firstOrNull() == ch.name) return
    val next = (listOf(ch.name) + state.recent.filter { it != ch.name }).take(12)
    state.recent = next
    Store.prefs(ctx).edit().putString("recent", next.joinToString("\n")).apply()
}

fun loadExtras(ctx: Context, state: IptvState) {
    val p = Store.prefs(ctx)
    state.hidden = p.getStringSet("hidden", emptySet())?.toSet() ?: emptySet()
    state.hiddenGroups = p.getStringSet("hidden_groups", emptySet())?.toSet() ?: emptySet()
    state.recent = (p.getString("recent", "") ?: "").split("\n").filter { it.isNotBlank() }
}

/** Small centered menu: a title, a list of actions and Cancel. */
@Composable
fun MenuDialog(title: String, items: List<Pair<String, () -> Unit>>, onClose: () -> Unit) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .width(380.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF151517))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            items.forEachIndexed { i, item ->
                Box(if (i == 0) Modifier.focusRequester(first) else Modifier) {
                    TvButton(item.first) { item.second(); onClose() }
                }
            }
            TvButton("Cancel") { onClose() }
        }
        LaunchedEffect(Unit) { first.requestFocus() }
    }
}

@Composable
fun ChannelMenu(state: IptvState, ch: Channel, ctx: Context, onClose: () -> Unit) {
    MenuDialog(
        ch.name,
        listOf(
            (if (ch.name in state.favorites) "Remove from favorites" else "Add to favorites") to { toggleFavorite(ctx, state, ch) },
            "Hide this channel" to { toggleHiddenChannel(ctx, state, ch) }
        ),
        onClose
    )
}

@Composable
fun GroupMenu(state: IptvState, group: String, ctx: Context, onClose: () -> Unit) {
    MenuDialog(
        group,
        listOf("Hide this category" to { toggleHiddenGroup(ctx, state, group) }),
        onClose
    )
}

/** Type (or use the remote's microphone) to find a channel by name; OK plays it full screen. */
@Composable
fun SearchDialog(state: IptvState, actions: Actions, onClose: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val fm = LocalFocusManager.current
    val results = remember(q, state.channels.size, state.hidden, state.hiddenGroups) {
        if (q.isBlank()) emptyList() else visibleChannels(state).filter { it.name.contains(q, ignoreCase = true) }.take(40)
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .width(560.dp)
                .heightIn(max = 520.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF151517))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Search channels", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = q,
                onValueChange = { q = it },
                placeholder = { Text("Channel name", color = TextMuted) },
                textStyle = TextStyle(color = TextPrimary, fontSize = 14.sp),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { fm.moveFocus(FocusDirection.Down) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
            )
            if (q.isNotBlank() && results.isEmpty()) {
                Text("No channels match", color = TextMuted, fontSize = 13.sp)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(results) { ch ->
                    Surface(
                        onClick = { onClose(); actions.onOpenFullscreen(ch) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                        colors = ClickableSurfaceDefaults.colors(containerColor = CardBg, focusedContainerColor = CardFocus),
                        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Accent))),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f)
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(ch.name, color = TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(ch.group, color = TextMuted, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

/** Live numbers from VLC, shown top-left in full screen when switched on from the gear panel. */
@Composable
fun StatsOverlay(vlc: VlcController, modifier: Modifier) {
    var text by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            try {
                val m = vlc.mediaPlayer.media as? org.videolan.libvlc.Media
                val s = m?.stats
                text = if (s != null) {
                    "In ${(s.demuxBitrate * 8000).toInt()} kb/s   shown ${s.displayedPictures}   dropped ${s.lostPictures}   audio lost ${s.lostAbuffers}"
                } else ""
                m?.release()
            } catch (e: Exception) {
                text = ""
            }
            delay(1000)
        }
    }
    if (text.isNotEmpty()) {
        Text(
            text,
            color = Color.White,
            fontSize = 12.sp,
            modifier = modifier.background(Color(0xAA000000)).padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
