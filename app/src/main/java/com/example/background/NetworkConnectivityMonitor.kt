package com.example.background

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Monitors live device internet availability so interrupted background tasks
 * (e.g., mid-project network drop) can cleanly enter WAITING_FOR_NETWORK and
 * resume automatically from their exact checkpoint once connectivity returns.
 */
class NetworkConnectivityMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val connectivityManager: ConnectivityManager? = runCatching {
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }.getOrNull()

    private val _isOnline = MutableStateFlow(computeIsConnected())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private var callbackRegistered = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refreshState()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            refreshState()
        }

        override fun onLost(network: Network) {
            refreshState()
        }

        override fun onUnavailable() {
            refreshState()
        }
    }

    init {
        registerCallbackSafely()
    }

    private fun registerCallbackSafely() {
        val cm = connectivityManager ?: return
        if (callbackRegistered) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(networkCallback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, networkCallback)
            }
            callbackRegistered = true
        }
    }

    fun isCurrentlyConnected(): Boolean {
        val connected = computeIsConnected()
        _isOnline.value = connected
        return connected
    }

    fun refreshState() {
        _isOnline.value = computeIsConnected()
    }

    private fun computeIsConnected(): Boolean {
        val cm = connectivityManager ?: return true
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return@runCatching false
                val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
                val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val validatedOrNotApplicable = if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    true
                } else {
                    // Some VPNs / emulators expose INTERNET + TRANSPORT without VALIDATED flag immediately
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                }
                hasInternet && validatedOrNotApplicable
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        }.getOrDefault(true)
    }

    fun unregister() {
        val cm = connectivityManager ?: return
        if (!callbackRegistered) return
        runCatching {
            cm.unregisterNetworkCallback(networkCallback)
            callbackRegistered = false
        }
    }
}
