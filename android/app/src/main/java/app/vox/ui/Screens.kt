package app.vox.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Process
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vox.Mesh
import app.vox.core.CallInfo
import app.vox.core.CallState
import app.vox.core.ChatMessage
import app.vox.core.Group
import app.vox.core.Messenger
import app.vox.core.MsgKind
import app.vox.core.MsgStatus
import app.vox.core.PeerInfo
import app.vox.ui.components.BtnStyle
import app.vox.ui.components.CheckRing
import app.vox.ui.components.Emblem
import app.vox.ui.components.GothicTitle
import app.vox.ui.components.HoldButton
import app.vox.ui.components.IncomingBlock
import app.vox.ui.components.Label
import app.vox.ui.components.LeverSwitch
import app.vox.ui.components.OutgoingBlock
import app.vox.ui.components.PText
import app.vox.ui.components.Panel
import app.vox.ui.components.Rule
import app.vox.ui.components.TerminalField
import app.vox.ui.components.TickBox
import app.vox.ui.components.VoxButton
import app.vox.ui.components.greenPictFilter
import app.vox.ui.theme.CogFonts
import app.vox.ui.theme.Phos
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

private fun convoTitle(convo: String, peers: List<PeerInfo>, groups: List<Group>): String = when {
    convo == Messenger.MESH -> "Open Vox-Net"
    convo.startsWith("dm:") -> peers.firstOrNull { it.id == convo.removePrefix("dm:") }?.nick ?: convo.removePrefix("dm:").take(6)
    convo.startsWith("grp:") -> groups.firstOrNull { it.id == convo.removePrefix("grp:") }?.name ?: "Squad"
    else -> convo
}

private fun clock(ts: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))

// ====================================================================== home

private enum class HomeTab(val label: String, val title: String, val subtitle: String) {
    Channels("Channels", "Vox Channels", "++ BY THE GRACE OF THE OMNISSIAH ++"),
    Auspex("Auspex", "Auspex", "PROXIMITY AUGUR-ARRAY"),
    Rites("Rites", "Cogitator Rites", "TECH-PRIEST CONFIGURATION"),
}

@Composable
fun HomeScreen(mesh: Mesh, onOpenChat: (String) -> Unit, onNewGroup: () -> Unit) {
    var tab by remember { mutableStateOf(HomeTab.Channels) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (tab == HomeTab.Channels) Emblem(Modifier.size(34.dp))
            GothicTitle(tab.title, size = 30.sp)
            Label(tab.subtitle, color = Phos.Muted, size = 11.sp)
        }
        Rule(Modifier.padding(vertical = 4.dp))
        Box(Modifier.weight(1f)) {
            when (tab) {
                HomeTab.Channels -> ChatsTab(mesh, onOpenChat, onNewGroup)
                HomeTab.Auspex -> AuspexTab(mesh, onOpenChat)
                HomeTab.Rites -> RitesTab(mesh)
            }
        }
        TabBar(tab) { tab = it }
    }
}

@Composable
private fun TabBar(selected: HomeTab, onSelect: (HomeTab) -> Unit) {
    Column {
        Box(Modifier.fillMaxWidth().height(2.dp).background(Phos.MetalLight))
        Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xFF0B140E), Color(0xFF030604))))) {
            HomeTab.entries.forEach { t ->
                val on = t == selected
                val tint = if (on) Phos.Green else Color(0xFF3D8F5C)
                Column(
                    Modifier.weight(1f).clickable { onSelect(t) }.padding(top = 8.dp, bottom = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Canvas(Modifier.size(24.dp)) {
                        val s = Stroke(1.6.dp.toPx())
                        val c = center
                        val r = size.minDimension / 2 - 2.dp.toPx()
                        when (t) {
                            HomeTab.Channels -> {
                                drawRect(tint, Offset(c.x - r * 0.8f, c.y - r), Size(r * 1.6f, r * 2f), style = s)
                                drawLine(tint, Offset(c.x - r * 0.4f, c.y - r * 0.3f), Offset(c.x + r * 0.4f, c.y - r * 0.3f), 1.5.dp.toPx())
                                drawLine(tint, Offset(c.x - r * 0.4f, c.y + r * 0.2f), Offset(c.x + r * 0.2f, c.y + r * 0.2f), 1.5.dp.toPx())
                            }
                            HomeTab.Auspex -> {
                                drawCircle(tint, r, c, style = s)
                                drawCircle(tint, r * 0.5f, c, style = s)
                                drawLine(tint, c, Offset(c.x + r * 0.7f, c.y - r * 0.7f), 1.6.dp.toPx())
                            }
                            HomeTab.Rites -> {
                                drawCircle(tint, r * 0.35f, c, style = s)
                                drawCircle(tint, r * 0.72f, c, style = s)
                                for (i in 0 until 8) {
                                    val a = Math.toRadians(i * 45.0)
                                    drawLine(
                                        tint,
                                        Offset(c.x + (r * 0.72f * cos(a)).toFloat(), c.y + (r * 0.72f * sin(a)).toFloat()),
                                        Offset(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat()), 2.dp.toPx(),
                                    )
                                }
                            }
                        }
                    }
                    Label(t.label, color = tint, size = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun ChatsTab(mesh: Mesh, onOpenChat: (String) -> Unit, onNewGroup: () -> Unit) {
    val m = mesh.messenger
    val all by m.messages.collectAsStateWithLifecycle()
    val peers by m.peers.collectAsStateWithLifecycle()
    val groups by m.groups.collectAsStateWithLifecycle()
    val marks by mesh.readMarks.collectAsStateWithLifecycle()
    fun unread(convo: String): Int =
        all[convo].orEmpty().count { !it.outgoing && it.kind != MsgKind.SYSTEM && it.ts > (marks[convo] ?: 0L) }
    val keys = (all.keys + groups.map { "grp:" + it.id }).filter { it != Messenger.MESH }
        .sortedByDescending { all[it]?.lastOrNull()?.ts ?: 0L }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
            VoxButton("+ Muster a squad", onNewGroup, style = BtnStyle.Dark, small = true)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = Messenger.MESH) {
                ConvoRow("Open Vox-Net", "All souls within vox-range", "✠", live = true, unread = unread(Messenger.MESH)) { onOpenChat(Messenger.MESH) }
            }
            items(keys, key = { it }) { convo ->
                val last = all[convo]?.lastOrNull()
                val title = convoTitle(convo, peers, groups)
                val preview = when {
                    last == null -> "No transmissions yet"
                    last.kind == MsgKind.IMAGE -> "[ PICT ]"
                    last.kind == MsgKind.VOICE -> "[ VOX-CLIP ]"
                    else -> last.text
                }
                ConvoRow(title, preview, if (convo.startsWith("grp:")) "☩" else title.take(1).uppercase(), unread = unread(convo)) { onOpenChat(convo) }
            }
        }
    }
}

@Composable
private fun ConvoRow(title: String, preview: String, sigil: String, live: Boolean = false, unread: Int = 0, onClick: () -> Unit) {
    Panel(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(CutCornerShape(10.dp)).background(Color(0xFF020A05)).border(1.5.dp, Phos.Green, CutCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) { PText(sigil, size = 20.sp, color = Phos.Green) }
            Column(Modifier.padding(start = 12.dp)) {
                PText(title.uppercase(), size = 20.sp, letterSpacing = 1.5.sp, maxLines = 1)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (live) Box(Modifier.padding(end = 6.dp).size(7.dp).clip(CircleShape).background(Phos.Green))
                    PText(preview, size = 18.sp, color = Phos.Muted, glow = false, maxLines = 1)
                }
            }
            if (unread > 0) {
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                Box(
                    Modifier.clip(CutCornerShape(4.dp)).background(Phos.Blood).border(1.dp, Phos.BloodLight, CutCornerShape(4.dp))
                        .padding(horizontal = 7.dp, vertical = 1.dp),
                ) { PText(if (unread > 99) "99+" else unread.toString(), size = 18.sp, color = Color(0xFFFFD9D4), glow = false) }
            }
        }
    }
}

// ---------------------------------------------------------------------- auspex

@Composable
private fun AuspexTab(mesh: Mesh, onOpenChat: (String) -> Unit) {
    val m = mesh.messenger
    val peers by m.peers.collectAsStateWithLifecycle()
    val links by m.linkCount.collectAsStateWithLifecycle()
    val status by mesh.ble.status.collectAsStateWithLifecycle()
    val now = System.currentTimeMillis()
    val online = peers.count { it.online }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        PText("++ SCANNING 2.4 GHZ BAND ++ $online CONTACTS", size = 17.sp, color = Phos.Green)
        PText("${status.uppercase()} · LINKS: $links", size = 15.sp, color = Phos.Muted, glow = false)
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) { Radar(peers) }
        if (peers.isEmpty()) PText("AUSPEX RETURNS NO CONTACTS", size = 19.sp, color = Phos.GreenDim, modifier = Modifier.padding(top = 8.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(peers, key = { it.id }) { p ->
                val age = now - p.lastSeen
                val bars = when {
                    !p.online -> 0
                    age < 12_000 -> 4
                    age < 24_000 -> 3
                    else -> 2
                }
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenChat("dm:" + p.id) }.padding(vertical = 9.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PText(p.nick.uppercase(), Modifier.weight(1f), size = 20.sp, color = if (p.online) Phos.Green else Phos.GreenDim, maxLines = 1)
                    PText(if (p.online) "ONLINE" else "NO RETURN", size = 16.sp, color = if (p.online) Phos.Green else Phos.GreenDim, glow = false)
                    Row(Modifier.padding(start = 10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                        for (i in 1..4) {
                            Box(Modifier.size(width = 4.dp, height = (i * 3 + 2).dp).background(if (i <= bars) Phos.Green else Color(0xFF143A22)))
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Phos.GreenDeep.copy(alpha = 0.6f)))
            }
        }
    }
}

/** Radar picture. Positions are only for show: Bluetooth gives no direction. */
@Composable
private fun Radar(peers: List<PeerInfo>) {
    val t = rememberInfiniteTransition(label = "radar")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(3600, easing = LinearEasing)), label = "sweep")
    val pulse by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "blip")
    Canvas(Modifier.size(240.dp)) {
        val r = size.minDimension / 2
        val c = center
        drawCircle(Brush.radialGradient(listOf(Phos.Green.copy(alpha = 0.06f), Color.Black.copy(alpha = 0.7f)), c, r), r, c)
        for (i in 1..3) drawCircle(Phos.Green.copy(alpha = 0.28f), r * i / 3f, c, style = Stroke(1.dp.toPx()))
        drawLine(Phos.Green.copy(alpha = 0.25f), Offset(c.x, 0f), Offset(c.x, size.height), 1.dp.toPx())
        drawLine(Phos.Green.copy(alpha = 0.25f), Offset(0f, c.y), Offset(size.width, c.y), 1.dp.toPx())
        rotate(angle, c) {
            drawCircle(
                Brush.sweepGradient(
                    0f to Color.Transparent, 0.8f to Color.Transparent, 1f to Phos.Green.copy(alpha = 0.55f), center = c,
                ),
                r, c,
            )
        }
        drawCircle(Phos.GreenDim, r, c, style = Stroke(2.dp.toPx()))
        peers.forEach { p ->
            val h = abs(p.id.hashCode())
            val a = Math.toRadians((h % 360).toDouble())
            val d = if (p.online) 0.25f + ((h / 7) % 55) / 100f else 0.88f
            val pos = Offset(c.x + (sin(a) * d * r).toFloat(), c.y - (cos(a) * d * r).toFloat())
            if (p.online) {
                drawCircle(Phos.Green.copy(alpha = 0.25f * pulse), 9.dp.toPx(), pos)
                drawCircle(Phos.Green.copy(alpha = pulse), 4.5.dp.toPx(), pos)
            } else {
                drawCircle(Phos.GreenDim, 3.dp.toPx(), pos)
            }
        }
        drawCircle(Phos.Amber, 5.dp.toPx(), c)
    }
}

// ---------------------------------------------------------------------- rites

@Composable
private fun SectionLabel(text: String) {
    Label("[ $text ]", color = Phos.Soft, size = 12.sp)
}

@Composable
private fun RitesTab(mesh: Mesh) {
    val m = mesh.messenger
    val nick by m.nickname.collectAsStateWithLifecycle()
    var edit by remember(nick) { mutableStateOf(nick) }
    var confirmWipe by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel("DESIGNATION")
                TerminalField(edit, { edit = it.take(24) }, Modifier.fillMaxWidth())
                VoxButton("Inscribe", { m.setNickname(edit) }, small = true)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionLabel("VOX IDENT")
                PText(m.myId.chunked(4).joinToString(" "), size = 20.sp, color = Phos.Green)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionLabel("GENE-SEAL")
                PText(m.myFingerprint, size = 20.sp, color = Phos.Green)
                PText("Compare this seal in person before trusting a new voice.", size = 17.sp, color = Phos.Muted, glow = false)
            }
        }
        item { RelayPanel(mesh) }
        item {
            ExterminatusButton { confirmWipe = true }
        }
    }

    if (confirmWipe) {
        Dialog(onDismissRequest = { confirmWipe = false }) {
            val shape = CutCornerShape(10.dp)
            Column(
                Modifier.clip(shape).background(Color(0xFF0C0505)).border(1.5.dp, Phos.BloodLight, shape).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                GothicTitle("Purge all records?", size = 26.sp, color = Phos.BloodLight)
                PText(
                    "Your identity, scrolls, squads and picts will be burned. Not even the Emperor shall recall them.",
                    Modifier.padding(vertical = 12.dp), size = 19.sp, color = Color(0xFFFFB0A8), glow = false, textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    VoxButton("Abort", { confirmWipe = false }, style = BtnStyle.Dark)
                    VoxButton("Purge", {
                        m.wipeEverything()
                        Thread {
                            Thread.sleep(600)
                            Process.killProcess(Process.myPid())
                        }.start()
                    }, style = BtnStyle.Danger)
                }
            }
        }
    }
}

@Composable
private fun RelayPanel(mesh: Mesh) {
    val status by mesh.net.status.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(mesh.netEnabled) }
    var url by remember { mutableStateOf(mesh.netUrl) }
    var pass by remember { mutableStateOf(mesh.netPassphrase) }
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    SectionLabel("ASTROPATHIC RELAY")
                    PText("Use the warp-net when the vox-range fails", size = 17.sp, color = Phos.Muted, glow = false)
                }
                LeverSwitch(enabled, { enabled = it })
            }
            SectionLabel("CIPHER LITANY")
            TerminalField(pass, { pass = it }, Modifier.fillMaxWidth(), placeholder = "same on both vox-casters", secret = true)
            SectionLabel("RELAY SHRINE")
            TerminalField(url, { url = it }, Modifier.fillMaxWidth(), size = 16.sp)
            VoxButton("Bind relay", { mesh.applyInternet(enabled, url, pass) }, small = true)
            PText("RELAY: ${status.uppercase()}", size = 18.sp, color = Phos.Green)
            PText(
                "Every transmission is sealed twice. The shrine sees only static and your location. Use a long litany and share it only with those you trust.",
                size = 16.sp, color = Phos.Muted, glow = false,
            )
        }
    }
}

@Composable
private fun ExterminatusButton(onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(CutCornerShape(4.dp))
            .clickable(onClick = onClick)
            .drawBehind {
                val w = 14.dp.toPx()
                var x = -size.height
                var i = 0
                while (x < size.width) {
                    val p = Path().apply {
                        moveTo(x, size.height); lineTo(x + w, size.height); lineTo(x + w + size.height, 0f); lineTo(x + size.height, 0f); close()
                    }
                    drawPath(p, if (i % 2 == 0) Color(0xFF8A1212) else Color(0xFF12090A))
                    x += w
                    i++
                }
            }
            .padding(vertical = 6.dp, horizontal = 0.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp)
                .background(Brush.verticalGradient(listOf(Color(0xFFC9261D), Color(0xFF5E0B0B))))
                .border(1.dp, Color(0xFFFF6A5E))
                .padding(vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            PText("EXTERMINATUS", size = 16.sp, color = Color(0xFFFFE9E4), font = CogFonts.Label, glow = false, letterSpacing = 5.sp)
        }
    }
}

// ====================================================================== chat

private fun compressImage(context: Context, uri: Uri): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / sample > 1000 || bounds.outHeight / sample > 1000) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
    val scale = minOf(1f, 360f / maxOf(bmp.width, bmp.height))
    val scaled = if (scale < 1f) {
        Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
    } else {
        bmp
    }
    var quality = 55
    while (true) {
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (out.size() <= 45_000 || quality <= 20) return out.toByteArray()
        quality -= 10
    }
}

/** Returns a function that runs `action` once the microphone permission is granted, asking for it first if needed. */
@Composable
private fun rememberMicGate(): ((() -> Unit) -> Unit) {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) pending?.invoke()
        pending = null
    }
    return { action ->
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pending = action
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

@Composable
fun ChatScreen(mesh: Mesh, convo: String, onBack: () -> Unit, onGroupInfo: (String) -> Unit) {
    val m = mesh.messenger
    val all by m.messages.collectAsStateWithLifecycle()
    val peers by m.peers.collectAsStateWithLifecycle()
    val groups by m.groups.collectAsStateWithLifecycle()
    val list = all[convo].orEmpty()
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val micGate = rememberMicGate()
    // True when the newest message is on screen (or the list is empty).
    val atBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            last == null || last.index >= info.totalItemsCount - 1
        }
    }
    var seenCount by remember { mutableIntStateOf(list.size) }
    LaunchedEffect(list.size, list.lastOrNull()?.id) {
        if (list.isEmpty()) return@LaunchedEffect
        val firstOpen = seenCount == 0 || listState.firstVisibleItemIndex == 0 && listState.layoutInfo.totalItemsCount == 0
        if (atBottom || list.last().outgoing || firstOpen) {
            listState.scrollToItem(list.lastIndex)
            seenCount = list.size
        }
    }
    LaunchedEffect(atBottom) { if (atBottom) seenCount = list.size }
    LaunchedEffect(list.size, list.lastOrNull()?.id) { mesh.markRead(convo) }
    LaunchedEffect(Unit) {
        if (list.isNotEmpty()) listState.scrollToItem(list.lastIndex) // open at the newest message
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            Thread {
                val bytes = compressImage(context, uri)
                if (bytes != null) m.sendFile(convo, Messenger.MIME_IMAGE, "photo.jpg", bytes)
            }.start()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            VoxButton("‹ Back", onBack, style = BtnStyle.Dark, small = true)
            GothicTitle(convoTitle(convo, peers, groups), Modifier.weight(1f).padding(horizontal = 6.dp), size = 22.sp)
            if (convo.startsWith("dm:")) {
                VoxButton("Vox-Link", { micGate { m.startCall(convo.removePrefix("dm:")) } }, small = true)
            } else if (convo.startsWith("grp:")) {
                VoxButton("Roster", { onGroupInfo(convo.removePrefix("grp:")) }, small = true)
            } else {
                Box(Modifier.size(width = 64.dp, height = 1.dp))
            }
        }
        Rule()
        PText(
            "+++ CHANNEL OPEN · SEALED +++", Modifier.fillMaxWidth().padding(top = 6.dp), size = 16.sp, color = Phos.GreenDim,
            glow = false, textAlign = TextAlign.Center,
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize(), state = listState,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(list, key = { it.id }) { msg -> MessageBubble(mesh, msg, showName = convo == Messenger.MESH || convo.startsWith("grp:")) }
            }
            val unseen = list.size - seenCount
            if (!atBottom && unseen > 0) {
                VoxButton(
                    "▼ $unseen new transmission" + if (unseen > 1) "s" else "",
                    { scope.launch { listState.animateScrollToItem(list.lastIndex); seenCount = list.size } },
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp), small = true,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(Phos.MetalLight))
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF030705)).padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (convo != Messenger.MESH) {
                VoxButton("Pict", { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, style = BtnStyle.Dark, small = true)
            }
            TerminalField(text, { text = it }, Modifier.weight(1f), placeholder = "Enter text…", singleLine = false)
            if (text.isBlank() && convo != Messenger.MESH) {
                HoldButton(
                    if (recording) "Release" else "Hold to Vox", recording,
                    Modifier.pointerInput(convo) {
                        detectTapGestures(onPress = {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                                micGate {}
                            } else {
                                recording = true
                                mesh.audio.startClip()
                                tryAwaitRelease()
                                recording = false
                                val clip = mesh.audio.finishClip()
                                if (clip != null) m.sendFile(convo, Messenger.MIME_VOICE, "voice note", clip)
                            }
                        })
                    },
                )
            } else {
                VoxButton("Transmit", { m.sendText(convo, text); text = "" }, small = true)
            }
        }
    }
}

@Composable
private fun MessageBubble(mesh: Mesh, msg: ChatMessage, showName: Boolean) {
    if (msg.kind == MsgKind.SYSTEM) {
        PText("+++ ${msg.text.uppercase()} +++", Modifier.fillMaxWidth().padding(vertical = 4.dp), size = 16.sp, color = Phos.GreenDim, glow = false, textAlign = TextAlign.Center)
        return
    }
    val mine = msg.outgoing
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.widthIn(max = 290.dp), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            if (showName && !mine) Label(msg.senderName, Modifier.padding(start = 4.dp, bottom = 3.dp), color = Phos.Muted, size = 10.sp)
            val ink = if (mine) Color(0xFF02140A) else Phos.Bone
            val body: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
                when (msg.kind) {
                    MsgKind.IMAGE -> PictContent(msg)
                    MsgKind.VOICE -> VoiceContent(mesh, msg, ink)
                    else -> PText(msg.text, size = 21.sp, color = ink, glow = !mine)
                }
            }
            if (mine) OutgoingBlock(content = body) else IncomingBlock(content = body)
            StatusLine(msg, mine)
        }
    }
}

@Composable
private fun StatusLine(msg: ChatMessage, mine: Boolean) {
    Row(Modifier.padding(top = 3.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        PText(clock(msg.ts) + "  ", size = 15.sp, color = Phos.GreenDim, glow = false)
        when {
            msg.status == MsgStatus.FAILED -> PText("SIGNAL LOST", size = 16.sp, color = Phos.BloodLight)
            !mine -> {}
            msg.status == MsgStatus.SENDING -> PText("TRANSMITTING…", size = 16.sp, color = Phos.Amber)
            msg.status == MsgStatus.SENT -> PText("SENT +", size = 16.sp, color = Phos.GreenDim)
            else -> {
                CheckRing()
                PText(" RECEIVED ++", size = 16.sp, color = Phos.Green)
            }
        }
    }
}

@Composable
private fun PictContent(msg: ChatMessage) {
    val path = msg.filePath
    if (path == null) {
        PText("RECEIVING PICT… ${msg.progress}%", size = 19.sp, color = Phos.Green)
        return
    }
    val bitmap = remember(path) { BitmapFactory.decodeFile(path)?.asImageBitmap() }
    if (bitmap != null) {
        Image(
            bitmap, contentDescription = "pict", contentScale = ContentScale.FillWidth, colorFilter = greenPictFilter(),
            modifier = Modifier.fillMaxWidth().border(1.dp, Color(0xFF02140A)),
        )
        PText("PICT-CAPTURE", size = 15.sp, color = Phos.Green, modifier = Modifier.padding(top = 2.dp))
    } else {
        PText("PICT CORRUPTED", size = 19.sp, color = Phos.BloodLight)
    }
}

private val WAVE = intArrayOf(6, 10, 16, 8, 20, 12, 22, 9, 14, 18, 7, 12, 20, 10, 6)

@Composable
private fun VoiceContent(mesh: Mesh, msg: ChatMessage, ink: Color) {
    val path = msg.filePath
    if (path == null) {
        PText("RECEIVING VOX-CLIP… ${msg.progress}%", size = 19.sp, color = ink)
        return
    }
    val seconds = remember(path) { mesh.audio.clipSeconds(path) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(if (ink == Phos.Bone) Phos.GreenDeep else Color(0xFF02140A)).clickable { mesh.audio.playClip(path) },
            contentAlignment = Alignment.Center,
        ) { PText("▶", size = 14.sp, color = Phos.Green, glow = false) }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            WAVE.forEach { h -> Box(Modifier.size(width = 3.dp, height = h.dp).background(ink)) }
        }
        PText("%.1fs".format(seconds), size = 17.sp, color = ink, glow = false)
    }
}

// ====================================================================== groups

@Composable
fun NewGroupScreen(mesh: Mesh, onBack: () -> Unit, onCreated: () -> Unit) {
    val m = mesh.messenger
    val peers by m.peers.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }
    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            VoxButton("‹ Back", onBack, style = BtnStyle.Dark, small = true)
            GothicTitle("Muster a Squad", Modifier.weight(1f), size = 26.sp)
            Box(Modifier.size(width = 56.dp, height = 1.dp))
        }
        Rule()
        SectionLabel("SQUAD DESIGNATION")
        TerminalField(name, { name = it.take(32) }, Modifier.fillMaxWidth(), placeholder = "e.g. Kasrkin-Seven")
        SectionLabel("ENLIST CONTACTS")
        LazyColumn(Modifier.weight(1f)) {
            items(peers, key = { it.id }) { p ->
                Row(
                    Modifier.fillMaxWidth().clickable { if (p.id in selected) selected.remove(p.id) else selected.add(p.id) }.padding(vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TickBox(p.id in selected)
                    PText(p.nick.uppercase() + if (p.online) "" else " (NO RETURN)", size = 20.sp, color = if (p.online) Phos.Green else Phos.GreenDim)
                }
            }
        }
        VoxButton("Muster", { m.createGroup(name, selected.toList()); onCreated() }, enabled = name.isNotBlank() && selected.isNotEmpty(), modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun GroupInfoScreen(mesh: Mesh, gid: String, onBack: () -> Unit) {
    val m = mesh.messenger
    val groups by m.groups.collectAsStateWithLifecycle()
    val peers by m.peers.collectAsStateWithLifecycle()
    val g = groups.firstOrNull { it.id == gid }
    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            VoxButton("‹ Back", onBack, style = BtnStyle.Dark, small = true)
            GothicTitle(g?.name ?: "Squad Roster", Modifier.weight(1f), size = 26.sp)
            Box(Modifier.size(width = 56.dp, height = 1.dp))
        }
        Rule()
        if (g == null) {
            PText("YOU ARE NO LONGER IN THIS SQUAD.", size = 20.sp, color = Phos.GreenDim)
            return@Column
        }
        SectionLabel("SQUAD ROSTER")
        for (member in g.members) {
            val name = if (member == m.myId) "YOU" else (peers.firstOrNull { it.id == member }?.nick ?: member.take(6)).uppercase()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                PText(name + if (member == g.owner) "  [COMMANDER]" else "", size = 20.sp)
                if (g.owner == m.myId && member != m.myId) VoxButton("Excommunicate", { m.removeMember(g.id, member) }, style = BtnStyle.Danger, small = true)
            }
        }
        PText(
            "Removing a soul gives the squad a new key. They may still read old scrolls, never new ones.",
            size = 17.sp, color = Phos.Muted, glow = false,
        )
    }
}

// ====================================================================== call

@Composable
fun CallOverlay(mesh: Mesh, call: CallInfo) {
    val m = mesh.messenger
    var speaker by remember { mutableStateOf(true) }
    val micGate = rememberMicGate()
    val micStatus by mesh.audio.micStatus.collectAsStateWithLifecycle()
    var seconds by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(call.state) {
        while (true) {
            seconds = ((System.currentTimeMillis() - call.startedAt) / 1000).toInt()
            delay(500)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            tick++
            delay(90)
        }
    }
    val active = call.state == CallState.ACTIVE
    val clockSec = remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            androidx.compose.runtime.withFrameNanos { clockSec.longValue = it }
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF010503))) {
        // static
        Canvas(Modifier.fillMaxSize()) {
            val rnd = Random(tick)
            repeat(420) {
                val a = if (rnd.nextFloat() < 0.08f) 0.5f else 0.12f
                drawRect(Phos.Green.copy(alpha = a), Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height), Size(2.dp.toPx(), 2.dp.toPx()))
            }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Emblem(Modifier.size(64.dp))
                GothicTitle(call.peerName, Modifier.padding(top = 10.dp), size = 38.sp)
                PText(
                    when (call.state) {
                        CallState.OUT_RINGING -> "OPENING VOX-LINK…"
                        CallState.IN_RINGING -> "INCOMING VOX-LINK"
                        else -> "VOX-LINK ESTABLISHED · %02d:%02d".format(seconds / 60, seconds % 60)
                    },
                    size = 20.sp, color = Phos.Green, letterSpacing = 2.sp,
                )
            }
            // oscilloscope
            Box(Modifier.fillMaxWidth().height(120.dp).background(Color(0xFF010401)).border(1.dp, Phos.GreenDim)) {
                Canvas(Modifier.fillMaxSize()) {
                    val t = clockSec.longValue / 1_000_000_000f
                    val grid = Phos.Green.copy(alpha = 0.12f)
                    var gx = 0f
                    while (gx < size.width) { drawLine(grid, Offset(gx, 0f), Offset(gx, size.height), 1f); gx += 34.dp.toPx() }
                    var gy = 0f
                    while (gy < size.height) { drawLine(grid, Offset(0f, gy), Offset(size.width, gy), 1f); gy += 30.dp.toPx() }
                    val amp = if (active) 18.dp.toPx() + 14.dp.toPx() * abs(sin(t * 0.7f)) else 4.dp.toPx()
                    val wave = Path()
                    var x = 0f
                    while (x <= size.width) {
                        val y = size.height / 2 +
                            sin(x * 0.045f + t * 3f) * amp * sin(x * 0.012f + t) +
                            sin(x * 0.13f + t * 5f) * amp * 0.35f +
                            (Random(x.toInt() + (t * 20).toInt()).nextFloat() - 0.5f) * (if (active) 6f else 12f)
                        if (x == 0f) wave.moveTo(x, y) else wave.lineTo(x, y)
                        x += 3.dp.toPx()
                    }
                    drawPath(wave, Phos.Green.copy(alpha = 0.25f), style = Stroke(6.dp.toPx()))
                    drawPath(wave, Phos.Green, style = Stroke(2.dp.toPx()))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (call.state == CallState.IN_RINGING) VoxButton("Open link", { micGate { m.acceptCall() } })
                    VoxButton(if (call.state == CallState.IN_RINGING) "Decline" else "Sever link", { m.endCall() }, style = BtnStyle.Danger)
                    if (active) VoxButton(if (speaker) "Vox-Horn on" else "Vox-Horn", { speaker = !speaker; mesh.audio.setSpeaker(speaker) }, style = BtnStyle.Dark)
                }
                if (active) {
                    PText(
                        "MIC ${micStatus}  ·  SENT ${call.framesSent}  ·  HEARD ${call.framesReceived}",
                        size = 16.sp, color = if (micStatus == "LIVE") Phos.Green else Phos.Amber, glow = false, textAlign = TextAlign.Center,
                    )
                }
                PText("Use the volume buttons to adjust. Best within a few paces. Keep the screen lit.", size = 16.sp, color = Phos.Muted, glow = false, textAlign = TextAlign.Center)
            }
        }
    }
}
