package dev.martucc.raybanclaude

import android.Manifest
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import dev.martucc.raybanclaude.ui.CrashScreen
import dev.martucc.raybanclaude.ui.MainScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

  private val glasses get() = Assistant.glasses
  private var safeMode = false

  private val androidPermissions =
      registerForActivityResult(RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.BLUETOOTH_CONNECT] == true) initSdk()
      }

  // Il permesso fotocamera degli occhiali si concede nell'app Meta AI.
  private val glassesCameraPermission =
      registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        val status = result.getOrDefault(PermissionStatus.Denied)
        glasses.onCameraPermissionResult(status == PermissionStatus.Granted)
      }

  private val healthPermissions =
      registerForActivityResult(androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()) {
        Assistant.refreshHealth()
      }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val crash = CrashLog.read(this)
    if (crash != null) {
      safeMode = true
      setContent {
        CrashScreen(crash) {
          CrashLog.clear(this)
          safeMode = false
          recreate()
        }
      }
      return
    }
    Assistant.init(this)
    glasses.askCameraPermission = { runOnUiThread { askCameraNowOrOnReturn() } }
    Assistant.requestHealth = { perms ->
      runOnUiThread {
        runCatching { healthPermissions.launch(perms) }.onFailure {
          Log.w("MainActivity", "Health Connect", it)
          Assistant.openHealthSettings()
        }
      }
    }
    setContent {
      MainScreen(
          onRegister = { glasses.register(this) },
          onUnregister = { glasses.unregister(this) },
          onRequestCamera = { glassesCameraPermission.launch(Permission.CAMERA) },
      )
    }
  }

  override fun onStart() {
    super.onStart()
    if (safeMode) return
    Assistant.isInForeground = true
    androidPermissions.launch(
        arrayOf(
            Manifest.permission.BLUETOOTH,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
            Manifest.permission.SEND_SMS,
        )
    )
    if (sdkInitialized) lifecycleScope.launch { glasses.refreshCameraPermission() }
    if (cameraAskPending) {
      cameraAskPending = false
      runCatching { glassesCameraPermission.launch(Permission.CAMERA) }
    }
    Assistant.refreshHealth()
  }

  // Meta AI's camera prompt can only open while this screen is visible; otherwise wait for onStart.
  private var cameraAskPending = false

  private fun askCameraNowOrOnReturn() {
    cameraAskPending = !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    if (!cameraAskPending) runCatching { glassesCameraPermission.launch(Permission.CAMERA) }
  }

  override fun onDestroy() {
    if (!safeMode) {
      Assistant.glasses.askCameraPermission = null
      Assistant.requestHealth = null
    }
    super.onDestroy()
  }

  override fun onStop() {
    Assistant.isInForeground = false
    super.onStop()
  }

  private fun initSdk() {
    if (!sdkInitialized) {
      Wearables.initialize(applicationContext)
          .onSuccess { sdkInitialized = true }
          .onFailure { error, _ -> Log.e("MainActivity", "DAT init: ${error.description}") }
    }
    if (!sdkInitialized) return
    glasses.start()
    // Riaccende "Hey Claude" se era attivo (il servizio va avviato con l'app in primo piano).
    if (Assistant.store.wakeWordEnabled) Assistant.setWakeEnabled(true)
  }

  companion object {
    // Una volta per processo: l'SDK vive piu' a lungo dell'Activity.
    @Volatile private var sdkInitialized = false
  }
}
