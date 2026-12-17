package com.jyodroid.kunasismoayuda

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.jyodroid.kunasismoayuda.core.beacon.AndroidBeaconContext
import com.jyodroid.kunasismoayuda.core.data.settings.QuakeAlertInbox
import com.jyodroid.kunasismoayuda.core.data.offline.AndroidOutboxContext
import com.jyodroid.kunasismoayuda.core.location.AndroidLocationContext
import com.jyodroid.kunasismoayuda.di.initKoin
import com.jyodroid.kunasismoayuda.push.QuakeAlertNotifier
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertDeepLink
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertMessage
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {

    private val alertInbox: QuakeAlertInbox by inject()

    private val requestLocation = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { /* result handled lazily when the user triggers SOS */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        // KunaApp already set these and started Koin (both idempotent); kept so the Activity never
        // depends on the Application class having run first (e.g. instrumented tests).
        AndroidLocationContext.appContext = applicationContext
        AndroidOutboxContext.appContext = applicationContext
        AndroidBeaconContext.appContext = applicationContext
        initKoin()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Ask for location up front so an SOS can attach precise coordinates.
        requestLocation.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )

        // Launched by tapping a quake alert: App opens that quake's detail ("Qué hacer ahora"). Only on a
        // real launch: a re-created Activity (rotation, theme, font), a restore after process death and a
        // launch from Recents all hand back the same intent, and must not yank the user back to it.
        val fromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        if (savedInstanceState == null && !fromHistory) openTappedAlert(intent)

        setContent {
            App()
        }
    }

    // Each time the app comes to the front: old alerts leave the notification tray.
    override fun onStart() {
        super.onStart()
        QuakeAlertNotifier.clearStale(this)
    }

    // singleTop: a tap while the app is already open arrives here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openTappedAlert(intent)
    }

    /**
     * Opens the quake of a tapped alert, read from the inbox of alerts this device received, so another
     * app can't open a made-up quake by launching us with an id. The id is then cleared from the intent.
     */
    private fun openTappedAlert(intent: Intent?) {
        val id = QuakeAlertNotifier.alertIdFrom(intent) ?: return
        QuakeAlertNotifier.clearAlert(intent)
        // The id is already cleared, so this read must not die with the Activity (a rotation right after
        // the tap would otherwise lose the alert): run it on the process scope.
        KunaApp.processScope.launch {
            val msg = alertInbox.find(id)?.let(QuakeAlertMessage::parse) ?: return@launch
            QuakeAlertDeepLink.open(msg.quake)
        }
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    App()
}