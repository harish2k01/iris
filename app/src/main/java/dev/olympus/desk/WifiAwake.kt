package dev.olympus.desk

import android.content.Context
import android.net.wifi.WifiManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Keeps the phone's Wi-Fi out of power saving while Iris is on screen. Between messages Android otherwise
 * lets the radio sleep, which an always-on display that depends on one open connection does not want.
 */
class WifiAwake(context: Context) : DefaultLifecycleObserver {
    // Android 14 and later treat this mode as the low-latency one that replaces it.
    @Suppress("DEPRECATION")
    private val lock = context.applicationContext.getSystemService(WifiManager::class.java)
        ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "iris:display")
        ?.apply { setReferenceCounted(false) }

    override fun onStart(owner: LifecycleOwner) {
        lock?.acquire()
    }

    override fun onStop(owner: LifecycleOwner) {
        lock?.release()
    }
}
