package com.jyodroid.kunasismoayuda.ui.alerts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jyodroid.kunasismoayuda.core.data.settings.QuakeAlertSettingsStore
import com.jyodroid.kunasismoayuda.core.domain.model.AlertIntensity
import com.jyodroid.kunasismoayuda.core.domain.model.Country
import com.jyodroid.kunasismoayuda.core.domain.model.QuakeAlertSettings
import com.jyodroid.kunasismoayuda.core.domain.model.Region
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class QuakeAlertUiState(
    val settings: QuakeAlertSettings = QuakeAlertSettings.DEFAULT,
    val supported: Boolean = false,
    val loaded: Boolean = false,
    val syncing: Boolean = false,
    val result: QuakeAlertSubscriptions.SyncResult? = null,
    val permissionDenied: Boolean = false,
)

/** The "Alertas de sismo" settings: everything is stored on the device ([QuakeAlertSettingsStore]). */
class QuakeAlertSettingsViewModel(
    private val store: QuakeAlertSettingsStore,
    private val subscriptions: QuakeAlertSubscriptions,
) : ViewModel() {

    private val _state = MutableStateFlow(QuakeAlertUiState(supported = subscriptions.isSupported))
    val state: StateFlow<QuakeAlertUiState> = _state.asStateFlow()

    /** The country the app is browsing: the city list comes from it (alerts follow the area's own country). */
    private var country: Country = Country.DEFAULT

    /** Called on launch and on every country switch: re-checks the area and the subscription. */
    fun setCountry(country: Country) {
        this.country = country
        viewModelScope.launch {
            _state.update { it.copy(settings = store.get(), loaded = true) }
            sync()
        }
    }

    /** Call after the notification permission was granted (enabling) or for turning off. */
    fun setEnabled(enabled: Boolean) {
        _state.update { it.copy(permissionDenied = false) }
        save { it.copy(enabled = enabled) }
    }

    fun onPermissionDenied() = _state.update { it.copy(permissionDenied = true) }

    /**
     * Back from system settings with the permission now allowed, after it had been denied while turning
     * alerts on: finish what the user set out to do.
     */
    fun onPermissionGranted() {
        if (_state.value.permissionDenied) setEnabled(true)
    }

    fun setDistance(km: Int) = save { it.copy(maxDistanceKm = km) }

    fun setIntensity(intensity: AlertIntensity) = save { it.copy(intensity = intensity) }

    /**
     * The previous area (cell + country) stays until the first location fix replaces it, so a phone with
     * no fix yet keeps the alerts it had instead of losing them.
     */
    fun useDeviceLocation() = save { it.copy(useDeviceLocation = true, cityName = null) }

    fun chooseCity(region: Region) {
        val cityCountry = country
        save {
            val (lat, lon) = QuakeAlertSettings.cellOf(region.latitude, region.longitude)
            it.copy(useDeviceLocation = false, cityName = region.name, cellLat = lat, cellLon = lon, countryCode = cityCountry.code)
        }
    }

    /** "Restablecer valores recomendados": distance + intensity back to defaults; on/off and area kept. */
    fun resetToRecommended() = save { it.withRecommendedValues() }

    private fun save(change: (QuakeAlertSettings) -> QuakeAlertSettings) {
        viewModelScope.launch {
            // Atomic, so two quick taps (or a location refresh finishing) can't lose a change.
            val next = store.update(change)
            _state.update { it.copy(settings = next) }
            sync()
        }
    }

    private suspend fun sync() {
        _state.update { it.copy(syncing = true) }
        val result = subscriptions.sync(country)
        _state.update { it.copy(syncing = false, result = result, settings = store.get()) }
    }
}
