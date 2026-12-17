package com.jyodroid.kunasismoayuda

import android.app.Application
import com.jyodroid.kunasismoayuda.core.beacon.AndroidBeaconContext
import com.jyodroid.kunasismoayuda.core.data.offline.AndroidOutboxContext
import com.jyodroid.kunasismoayuda.core.location.AndroidLocationContext
import com.jyodroid.kunasismoayuda.di.initKoin
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertSubscriptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * Process entry point. The platform contexts + Koin start here (not only in MainActivity) because a quake
 * alert can wake the process through [com.jyodroid.kunasismoayuda.push.KunaMessagingService] with no
 * Activity, and it needs the settings store (file storage) and DI.
 */
class KunaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidLocationContext.appContext = applicationContext
        AndroidOutboxContext.appContext = applicationContext
        AndroidBeaconContext.appContext = applicationContext
        initKoin()
        // A backup restores Firebase's auto-init flag but not our alert state: drop what Firebase made.
        processScope.launch {
            runCatching { GlobalContext.get().get<QuakeAlertSubscriptions>().reconcileAtLaunch() }
        }
    }

    companion object {
        /**
         * Work that must outlive the component that started it (a service FCM may destroy right after
         * onNewToken, an Activity re-created mid-read). Never cancelled: it lives as long as the process.
         */
        val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
