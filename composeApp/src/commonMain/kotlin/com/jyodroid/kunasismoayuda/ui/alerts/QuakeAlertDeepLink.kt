package com.jyodroid.kunasismoayuda.ui.alerts

import com.jyodroid.kunasismoayuda.core.domain.model.Quake
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A tapped quake alert waiting to be shown: the platform entry point (Android `MainActivity`) puts the
 * quake here, and `App` opens its detail with "Qué hacer ahora" and clears it.
 */
object QuakeAlertDeepLink {
    private val _pending = MutableStateFlow<Quake?>(null)
    val pending: StateFlow<Quake?> = _pending.asStateFlow()

    fun open(quake: Quake) {
        _pending.value = quake
    }

    fun consume() {
        _pending.value = null
    }
}
