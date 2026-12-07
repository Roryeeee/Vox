package app.vox.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Process
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

private fun convoTitle(convo: String, peers: List<PeerInfo>, groups: List<Group>): String = when {
    convo == Messenger.MESH -> "Mesh (everyone nearby)"
    convo.startsWith("dm:") -> peers.firstOrNull { it.id == convo.removePrefix("dm:") }?.nick ?: convo.removePrefix("dm:").take(6)
    convo.startsWith("grp:") -> groups.firstOrNull { it.id == convo.removePrefix("grp:") }?.name ?: "Group"
    else -> convo
}

private fun clock(ts: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))

// ====================================================================== home

@Composable
fun HomeScreen(mesh: Mesh, onOpenChat: (String) -> Unit, onNewGroup: () -> Unit) {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Text("Vox", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(16.dp))
        TabRow(selectedTabIndex = tab) {
            listOf("Chats", "Nearby", "Settings").forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
            }
        }
        when (tab) {
            0 -> ChatsTab(mesh, onOpenChat, onNewGroup)
            1 -> NearbyTab(mesh, onOpenChat)
            else -> SettingsTab(mesh)
        }
    }
}

@Composable
private fun ChatsTab(mesh: Mesh, onOpenChat: (String) -> Unit, onNewGroup: () -> Unit) {
    val m = mesh.messenger
    val all by m.messages.collectAsStateWithLifecycle()
    val peers by m.peers.collectAsStateWithLifecycle()
    val groups by m.groups.collectAsStateWithLifecycle()
    val keys = (all.keys + groups.map { "grp:" + it.id }).filter { it != Messenger.MESH }
        .sortedByDescending { all[it]?.lastOrNull()?.ts ?: 0L }

    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = onNewGroup, modifier = Modifier.padding(horizontal = 8.dp)) { Text("+ New group") }
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = Messenger.MESH) {
                ConvoRow(convoTitle(Messenger.MESH, peers, groups), all[Messenger.MESH]?.lastOrNull()) { onOpenChat(Messenger.MESH) }
            }
            items(keys, key = { it }) { convo ->
                ConvoRow(convoTitle(convo, peers, groups), all[convo]?.lastOrNull()) { onOpenChat(convo) }
            }
        }
    }
}

@Composable
private fun ConvoRow(title: String, last: ChatMessage?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        val preview = when {
            last == null -> "No messages yet"
            last.kind == MsgKind.IMAGE -> "Photo"
            last.kind == MsgKind.VOICE -> "Voice note"
            else -> last.text
        }
        Text(preview, style = MaterialTheme.typography.bodySmall, maxLines = 1)
    }
    HorizontalDivider()
}

@Composable
private fun NearbyTab(mesh: Mesh, onOpenChat: (String) -> Unit) {
    val m = mesh.messenger
    val peers by m.peers.collectAsStateWithLifecycle()
    val links by m.linkCount.collectAsStateWithLifecycle()
    val status by mesh.ble.status.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Text("$status · direct links: $links", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
        if (peers.isEmpty()) Text("Nobody found yet. Keep Vox open on both phones, close together.", modifier = Modifier.padding(horizontal = 16.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(peers, key = { it.id }) { p ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenChat("dm:" + p.id) }.padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(p.nick, style = MaterialTheme.typography.titleMedium)
                        Text(p.id, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(if (p.online) "online" else "offline")
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun SettingsTab(mesh: Mesh) {
    val m = mesh.messenger
    val nick by m.nickname.collectAsStateWithLifecycle()
    var edit by remember(nick) { mutableStateOf(nick) }
    var confirmWipe by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(value = edit, onValueChange = { edit = it.take(24) }, label = { Text("Your nickname") }, singleLine = true)
        Button(onClick = { m.setNickname(edit) }) { Text("Save nickname") }
        InternetSection(mesh)
        Text("Your ID", style = MaterialTheme.typography.titleSmall)
        Text(m.myId)
        Text("Fingerprint (compare with a friend in person)", style = MaterialTheme.typography.titleSmall)
        Text(m.myFingerprint)
        Text(
            "Messages are end-to-end encrypted. Keep the app open for the best range; the mesh keeps running in the background with a notification.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = { confirmWipe = true }) { Text("Panic: erase everything") }
    }
    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            title = { Text("Erase everything?") },
            text = { Text("This deletes your identity, chats, groups and files, then closes the app.") },
            confirmButton = {
                TextButton(onClick = {
                    m.wipeEverything()
                    Thread {
                        Thread.sleep(600)
                        Process.killProcess(Process.myPid())
                    }.start()
                }) { Text("Erase") }
            },
            dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun InternetSection(mesh: Mesh) {
    val status by mesh.net.status.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(mesh.netEnabled) }
    var url by remember { mutableStateOf(mesh.netUrl) }
    var pass by remember { mutableStateOf(mesh.netPassphrase) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Internet fallback", style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = enabled, onCheckedChange = { enabled = it })
            Text(if (enabled) "On" else "Off")
        }
        OutlinedTextField(value = pass, onValueChange = { pass = it }, label = { Text("Room passphrase (same on both phones)") }, singleLine = true)
        OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Server (MQTT over wss://)") }, singleLine = true)
        Button(onClick = { mesh.applyInternet(enabled, url, pass) }) { Text("Apply") }
        Text("Status: $status", style = MaterialTheme.typography.bodySmall)
        Text(
            "Messages are end-to-end encrypted and wrapped again with a key from your passphrase. The server only sees scrambled data and your IP address. Use a long passphrase and share it only with people you trust.",
            style = MaterialTheme.typography.bodySmall,
        )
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
    LaunchedEffect(list.size) { if (list.isNotEmpty()) listState.animateScrollToItem(list.size - 1) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            Thread {
                val bytes = compressImage(context, uri)
                if (bytes != null) m.sendFile(convo, Messenger.MIME_IMAGE, "photo.jpg", bytes)
            }.start()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
            Text(convoTitle(convo, peers, groups), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (convo.startsWith("dm:")) {
                TextButton(onClick = { m.startCall(convo.removePrefix("dm:")) }) { Text("Call") }
            } else if (convo.startsWith("grp:")) {
                TextButton(onClick = { onGroupInfo(convo.removePrefix("grp:")) }) { Text("Info") }
            }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
            items(list, key = { it.id }) { msg -> Bubble(mesh, msg, showName = convo == Messenger.MESH || convo.startsWith("grp:")) }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (convo != Messenger.MESH) {
                TextButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Photo") }
            }
            OutlinedTextField(
                value = text, onValueChange = { text = it }, modifier = Modifier.weight(1f),
                placeholder = { Text("Message") }, maxLines = 4,
            )
            if (text.isBlank() && convo != Messenger.MESH) {
                Box(
                    Modifier.padding(start = 6.dp).pointerInput(convo) {
                        detectTapGestures(onPress = {
                            recording = true
                            mesh.audio.startClip()
                            tryAwaitRelease()
                            recording = false
                            val clip = mesh.audio.finishClip()
                            if (clip != null) m.sendFile(convo, Messenger.MIME_VOICE, "voice note", clip)
                        })
                    },
                ) {
                    Surface(shape = RoundedCornerShape(20.dp), color = if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) {
                        Text(if (recording) "Release to send" else "Hold to talk", color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
                    }
                }
            } else {
                TextButton(onClick = { m.sendText(convo, text); text = "" }) { Text("Send") }
            }
        }
    }
}

@Composable
private fun Bubble(mesh: Mesh, msg: ChatMessage, showName: Boolean) {
    if (msg.kind == MsgKind.SYSTEM) {
        Text(msg.text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().padding(8.dp))
        return
    }
    val mine = msg.outgoing
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 280.dp),
        ) {
            Column(Modifier.padding(10.dp)) {
                if (showName && !mine) Text(msg.senderName, style = MaterialTheme.typography.labelSmall)
                when (msg.kind) {
                    MsgKind.IMAGE -> ImageContent(msg)
                    MsgKind.VOICE -> VoiceContent(mesh, msg)
                    else -> Text(msg.text)
                }
                val tick = when {
                    msg.status == MsgStatus.FAILED -> "failed"
                    !mine -> ""
                    msg.status == MsgStatus.SENDING -> "sending…"
                    msg.status == MsgStatus.SENT -> "sent"
                    else -> "delivered"
                }
                Text("${clock(msg.ts)} $tick", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ImageContent(msg: ChatMessage) {
    val path = msg.filePath
    if (path == null) {
        Text("Receiving photo… ${msg.progress}%")
        return
    }
    val bitmap = remember(path) { BitmapFactory.decodeFile(path)?.asImageBitmap() }
    if (bitmap != null) {
        Image(bitmap, contentDescription = "photo", contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth())
    } else {
        Text("Photo could not be opened")
    }
}

@Composable
private fun VoiceContent(mesh: Mesh, msg: ChatMessage) {
    val path = msg.filePath
    if (path == null) {
        Text("Receiving voice note… ${msg.progress}%")
        return
    }
    val seconds = remember(path) { mesh.audio.clipSeconds(path) }
    TextButton(onClick = { mesh.audio.playClip(path) }) { Text("Play voice note (${"%.1f".format(seconds)} s)") }
}

// ====================================================================== groups

@Composable
fun NewGroupScreen(mesh: Mesh, onBack: () -> Unit, onCreated: () -> Unit) {
    val m = mesh.messenger
    val peers by m.peers.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        Text("New group", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(value = name, onValueChange = { name = it.take(32) }, label = { Text("Group name") }, singleLine = true)
        Text("Add people (they must be nearby or recently seen)")
        LazyColumn(Modifier.weight(1f)) {
            items(peers, key = { it.id }) { p ->
                Row(Modifier.fillMaxWidth().clickable { if (p.id in selected) selected.remove(p.id) else selected.add(p.id) }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = p.id in selected, onCheckedChange = { if (it) selected.add(p.id) else selected.remove(p.id) })
                    Text(p.nick + if (p.online) "" else " (offline)")
                }
            }
        }
        Button(enabled = name.isNotBlank() && selected.isNotEmpty(), onClick = { m.createGroup(name, selected.toList()); onCreated() }) { Text("Create") }
    }
}

@Composable
fun GroupInfoScreen(mesh: Mesh, gid: String, onBack: () -> Unit) {
    val m = mesh.messenger
    val groups by m.groups.collectAsStateWithLifecycle()
    val peers by m.peers.collectAsStateWithLifecycle()
    val g = groups.firstOrNull { it.id == gid }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        if (g == null) {
            Text("You are no longer in this group.")
            return@Column
        }
        Text(g.name, style = MaterialTheme.typography.titleLarge)
        Text("Members", style = MaterialTheme.typography.titleSmall)
        for (member in g.members) {
            val name = if (member == m.myId) "You" else peers.firstOrNull { it.id == member }?.nick ?: member.take(6)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(name + if (member == g.owner) " (owner)" else "")
                if (g.owner == m.myId && member != m.myId) {
                    TextButton(onClick = { m.removeMember(g.id, member) }) { Text("Remove") }
                }
            }
        }
        Text(
            "Removing someone gives the group a new key. They can still read old messages but not new ones.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

// ====================================================================== call

@Composable
fun CallOverlay(mesh: Mesh, call: CallInfo) {
    val m = mesh.messenger
    var speaker by remember { mutableStateOf(false) }
    val seconds by produceState(0, call.state) {
        while (true) {
            value = ((System.currentTimeMillis() - call.startedAt) / 1000).toInt()
            delay(500)
        }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(call.peerName, style = MaterialTheme.typography.headlineMedium)
            Text(
                when (call.state) {
                    CallState.OUT_RINGING -> "Calling…"
                    CallState.IN_RINGING -> "Incoming call"
                    else -> "Connected  %d:%02d".format(seconds / 60, seconds % 60)
                },
                modifier = Modifier.padding(vertical = 16.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (call.state == CallState.IN_RINGING) Button(onClick = { m.acceptCall() }) { Text("Answer") }
                Button(onClick = { m.endCall() }) { Text(if (call.state == CallState.IN_RINGING) "Decline" else "End") }
                if (call.state == CallState.ACTIVE) {
                    Button(onClick = { speaker = !speaker; mesh.audio.setSpeaker(speaker) }) { Text(if (speaker) "Speaker on" else "Speaker off") }
                }
            }
            Text(
                "Calls work best within a few metres, or 1–2 phones apart. Keep the screen on.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 24.dp),
            )
        }
    }
}
