package com.freebuff.clearsky

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private val overlayOk = mutableStateOf(false)
    private val accessOk = mutableStateOf(false)

    private val captureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            try {
                val i = OverlayService.startIntent(this, res.resultCode, data)
                startService(i)
            } catch (t: Throwable) {
                AppState.log("Could not start the overlay service: ${t.message}")
                toast("Could not start protection: ${t.message}")
            }
        } else {
            toast("Screen capture was not allowed.")
        }
    }

    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppState.init(applicationContext)
        refresh()
        setContent {
            ClearSkyTheme {
                AppScreen(
                    overlayOk = overlayOk.value,
                    accessOk = accessOk.value,
                    onStart = ::onStartClicked,
                    onStop = { stopService(Intent(this, OverlayService::class.java)) },
                    onOpenOverlay = ::openOverlaySettings,
                    onOpenAccessibility = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AppState.ownUiVisible.value = true
        refresh()
    }

    override fun onPause() {
        AppState.ownUiVisible.value = false
        super.onPause()
    }

    private fun refresh() {
        overlayOk.value = Settings.canDrawOverlays(this)
        accessOk.value = AdAccessibilityService.isEnabled(this)
    }

    private fun onStartClicked() {
        if (AppState.running.value) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("Allow \"Display over other apps\" for ClearSky, then press Start again.")
            openOverlaySettings()
            return
        }
        if (!AdAccessibilityService.isEnabled(this)) {
            toast("Turn on ClearSky under Installed apps, then press Start again.")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        captureLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }
}
