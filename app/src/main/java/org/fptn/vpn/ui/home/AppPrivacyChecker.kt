package com.foxnet.app.ui.home

import android.content.Context
import android.content.pm.PackageManager
import com.foxnet.app.R

/** Fixed package lookups in the current Android profile only; no enumeration or telemetry. */
internal object AppPrivacyChecker {
    private const val PREFS = "foxnet_privacy_warning"
    private const val COUNT = "accepted_count"
    private val policy = PrivacyWarningPolicy()

    private val watched = linkedMapOf(
        "ru.oneme.app" to R.string.privacy_app_max,
        "com.yandex.browser" to R.string.privacy_app_yandex,
        "com.yandex.browser.beta" to R.string.privacy_app_yandex_beta,
        "com.yandex.browser.alpha" to R.string.privacy_app_yandex_alpha,
        "com.yandex.browser.lite" to R.string.privacy_app_yandex_lite,
        "com.yandex.browser.corp" to R.string.privacy_app_yandex_corp,
        "com.sapphire.webbrowser" to R.string.privacy_app_luna,
        "ru.sputnik.browser" to R.string.privacy_app_sputnik,
    )

    data class Prompt(val labels: List<Int>, val mode: PrivacyWarningPolicy.Mode)

    fun check(context: Context): Prompt? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val count = prefs.getInt(COUNT, 0)
        // No package lookup after a warning has already been accepted in this process.
        if (policy.mode(count, true) == null) return null
        val pm = context.packageManager
        val matches = watched.filterKeys { packageId ->
            try {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageId, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            } catch (_: RuntimeException) {
                // Advisory UI only: a platform lookup failure must never block VPN.
                false
            }
        }.values.toList()
        val mode = policy.mode(count, matches.isNotEmpty()) ?: return null
        return Prompt(matches, mode)
    }

    fun accept(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putInt(COUNT, policy.accept(prefs.getInt(COUNT, 0))).apply()
    }
}
