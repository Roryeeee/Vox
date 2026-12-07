package app.vox

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vox.ui.CallOverlay
import app.vox.ui.ChatScreen
import app.vox.ui.GroupInfoScreen
import app.vox.ui.HomeScreen
import app.vox.ui.NewGroupScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mesh = (application as VoxApp).mesh
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { VoxRoot(mesh) }
            }
        }
    }
}

private fun bluetoothPermissions(): List<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

private fun allPermissions(): List<String> {
    val list = bluetoothPermissions().toMutableList()
    list.add(Manifest.permission.RECORD_AUDIO)
    if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
    return list
}

private fun hasBluetoothPermissions(context: Context): Boolean =
    bluetoothPermissions().all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

private fun startMeshService(context: Context) {
    ContextCompat.startForegroundService(context, Intent(context, MeshService::class.java))
}

sealed interface Screen {
    data object Home : Screen
    data class Chat(val convo: String) : Screen
    data object NewGroup : Screen
    data class GroupInfo(val gid: String) : Screen
}

@Composable
fun VoxRoot(mesh: Mesh) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasBluetoothPermissions(context)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasBluetoothPermissions(context)
        if (granted) startMeshService(context)
    }
    LaunchedEffect(Unit) {
        if (granted) startMeshService(context) else launcher.launch(allPermissions().toTypedArray())
    }

    if (!granted) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Vox needs Bluetooth permission to find nearby phones.")
            Button(onClick = { launcher.launch(allPermissions().toTypedArray()) }, modifier = Modifier.padding(top = 16.dp)) {
                Text("Allow")
            }
        }
        return
    }

    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    BackHandler(enabled = screen != Screen.Home) { screen = Screen.Home }
    val call by mesh.messenger.call.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize()) {
        when (val s = screen) {
            Screen.Home -> HomeScreen(
                mesh,
                onOpenChat = { screen = Screen.Chat(it) },
                onNewGroup = { screen = Screen.NewGroup },
            )
            is Screen.Chat -> ChatScreen(
                mesh, s.convo,
                onBack = { screen = Screen.Home },
                onGroupInfo = { screen = Screen.GroupInfo(it) },
            )
            Screen.NewGroup -> NewGroupScreen(
                mesh,
                onBack = { screen = Screen.Home },
                onCreated = { screen = Screen.Home },
            )
            is Screen.GroupInfo -> GroupInfoScreen(mesh, s.gid, onBack = { screen = Screen.Chat("grp:" + s.gid) })
        }
        val activeCall = call
        if (activeCall != null) CallOverlay(mesh, activeCall)
    }
}
