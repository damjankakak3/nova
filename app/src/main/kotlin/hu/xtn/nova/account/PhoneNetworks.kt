package hu.xtn.nova.account

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.provider.Settings
import android.telephony.TelephonyManager
import hu.xtn.nova.protocol.account.PhoneNetwork
import hu.xtn.nova.protocol.account.PhoneNetwork.CarrierCheck
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.IOException
import kotlin.coroutines.resume

/** What the registration may know about the SIM card and the network. None of it needs a permission. */
fun Context.phoneNetwork(): PhoneNetwork {
    val telephony = getSystemService(TelephonyManager::class.java)
    val connectivity = getSystemService(ConnectivityManager::class.java)
    val hasSim = runCatching { telephony?.simState == TelephonyManager.SIM_STATE_READY }.getOrDefault(false)
    val isAirplaneMode = Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
    val transports = runCatching {
        @Suppress("DEPRECATION") // the active network alone would hide mobile data behind Wi-Fi
        connectivity?.allNetworks.orEmpty().mapNotNull { connectivity?.getNetworkCapabilities(it) }
    }.getOrDefault(emptyList())
    return PhoneNetwork(
        countryIso = runCatching { telephony?.networkCountryIso }.getOrNull().orEmpty(),
        operator = runCatching { telephony?.networkOperator }.getOrNull().orEmpty(),
        simOperator = runCatching { telephony?.simOperator }.getOrNull().orEmpty(),
        hasSim = hasSim,
        isVpnActive = transports.any { it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) },
        carrierCheck = when {
            isAirplaneMode -> CarrierCheck.AIRPLANE_MODE
            !hasSim -> CarrierCheck.NO_SIM
            transports.none { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } -> CarrierCheck.MOBILE_DATA_OFF
            else -> CarrierCheck.POSSIBLE
        },
    )
}

/** Mobile data held open for the carrier's check of the number, even while Wi-Fi is on. Call [release] when done. */
class MobileData(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null

    /** A client that goes only over mobile data and does not follow redirects. */
    suspend fun client(): OkHttpClient {
        val network = withTimeoutOrNull(TIMEOUT_MS) { request() } ?: throw IOException("mobile data is not available")
        return OkHttpClient.Builder()
            .socketFactory(network.socketFactory)
            .dns(
                object : Dns {
                    override fun lookup(hostname: String) = network.getAllByName(hostname).toList()
                },
            )
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private suspend fun request(): Network = suspendCancellableCoroutine { continuation ->
        release()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (continuation.isActive) continuation.resume(network)
            }
        }
        this.callback = callback
        connectivity.requestNetwork(request, callback)
        continuation.invokeOnCancellation { release() }
    }

    fun release() {
        callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        callback = null
    }

    private companion object {
        const val TIMEOUT_MS = 8_000L
    }
}
