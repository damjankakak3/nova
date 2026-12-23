package hu.xtn.nova.connection

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The network that apps use now. A new [id] means that connections over the previous one are dead. */
data class ActiveNetwork(val id: Long, val kind: Kind) {
    enum class Kind { WIFI, MOBILE, OTHER }
}

class NetworkMonitor(context: Context) {
    private val _network = MutableStateFlow<ActiveNetwork?>(null)

    /** Null while there is none. */
    val network: StateFlow<ActiveNetwork?> = _network.asStateFlow()

    init {
        context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    val kind = when {
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> ActiveNetwork.Kind.WIFI
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> ActiveNetwork.Kind.MOBILE
                        else -> ActiveNetwork.Kind.OTHER
                    }
                    _network.value = ActiveNetwork(network.networkHandle, kind)
                }

                override fun onLost(network: Network) {
                    if (_network.value?.id == network.networkHandle) _network.value = null
                }
            },
        )
    }
}
