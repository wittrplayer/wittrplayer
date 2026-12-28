package com.wittrplayer.app.data.network

import com.wittrplayer.app.service.AppLog
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** The phone's connection, as the downloads see it. Tests replace it. */
@Singleton
open class Networks @Inject constructor(@ApplicationContext private val context: Context) {

    private val manager get() = context.getSystemService(ConnectivityManager::class.java)

    open fun connection(): Connection = context.currentConnection()

    /** Android has reached the internet over the active network. */
    open fun hasInternet(): Boolean = context.hasWorkingInternet()

    /** Changes when the phone goes to another network. */
    open fun current(): Any? = manager?.activeNetwork

    /** What the downloads look at. Android reports far more, such as every change in the strength of the signal. */
    private data class Seen(val network: Network?, val isUnmetered: Boolean = false, val hasInternet: Boolean = false, val isBlocked: Boolean = false)

    /**
     * Something about the connection changed. Also once or twice right after the start, because Android then tells what there is now: so
     * collect it for as long as it is of interest. Waiting for the first one again and again is a loop that never waits (session 38).
     */
    open val changes: Flow<Unit> = callbackFlow<Seen?> {
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var last = Seen(null)
            private fun tell(now: Seen) { last = now; trySend(now) }
            // Android 8 and later follow "available" with the capabilities at once, so those are enough
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = tell(last.copy(
                network = network, isUnmetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ))
            override fun onLost(network: Network) = tell(Seen(null))
            /** From Android 10: the app itself may not use the network for a while, as when the phone sleeps. */
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) = tell(last.copy(isBlocked = blocked))
        }
        // Android refuses this now and then: some versions of Android 11 by mistake, and any when an app has too many of
        // these. The downloads then find out about the network at their regular check.
        val isRegistered = try {
            manager?.registerDefaultNetworkCallback(callback) != null
        } catch (e: RuntimeException) {
            AppLog.w("WP.Network", "Android does not tell about changes of the network", e)
            false
        }
        trySend(null)   // what changed before Android was listening to
        awaitClose { if (isRegistered) runCatching { manager?.unregisterNetworkCallback(callback) } }
    }.distinctUntilChanged().map { }.conflate()

    /**
     * A download broke off on network [used]. Finds out whether that was the phone's connection and not the server. Android may
     * not know yet that the internet is gone while the Wi-Fi is still there, so it is asked to look, and gets [VERDICT_MS].
     *
     * @param isStillWorking true when other data arrives in the meantime. Then the connection is fine.
     */
    open suspend fun isConnectionLost(used: Any?, isStillWorking: () -> Boolean): Boolean {
        fun isLost() = manager?.activeNetwork.let { it == null || it != used } || !hasInternet()
        if (isLost()) return true
        manager?.reportNetworkConnectivity(used as? Network, false)
        repeat((VERDICT_MS / POLL_MS).toInt()) {
            if (isStillWorking()) return false
            delay(POLL_MS)
            if (isLost()) return true
        }
        return false
    }

    private companion object {
        const val VERDICT_MS = 20_000L
        const val POLL_MS = 500L
    }
}
