package com.medvet.android.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Estado reactivo de conectividad para la UI global. */
interface ConnectivityObserver {
    val isOnline: StateFlow<Boolean>
}

@Singleton
class AndroidConnectivityObserver @Inject constructor(
    @param:ApplicationContext context: Context,
) : ConnectivityObserver {
    private val manager: ConnectivityManager? =
        context.getSystemService(ConnectivityManager::class.java)
    private val _isOnline = MutableStateFlow(manager.hasInternet())
    override val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    init {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                _isOnline.value = true
            }

            override fun onLost(network: Network) {
                _isOnline.value = manager.hasInternet()
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                _isOnline.value = capabilities.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_INTERNET,
                )
            }
        }
        runCatching { manager?.registerDefaultNetworkCallback(callback) }
    }
}

private fun ConnectivityManager?.hasInternet(): Boolean {
    val network = this?.activeNetwork ?: return false
    val capabilities = getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
