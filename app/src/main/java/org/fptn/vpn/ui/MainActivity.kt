package com.foxnet.app.ui

import com.foxnet.app.ui.theme.LocalPalette
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.WindowCompat
import android.os.Build
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.foxnet.app.ui.navigation.AppNavHost
import com.foxnet.app.ui.navigation.AppRoute
import com.foxnet.app.ui.theme.FptnTheme

/**
 * The single entry-point activity hosting the whole Compose UI. Every screen is a Compose
 * destination in [AppNavHost], and screen-to-screen navigation goes straight through the
 * `NavController` — no [intentForRoute] involved.
 *
 * Two ways in:
 * - Normal launch: starts at [AppRoute.SPLASH], which resolves the user's destination and
 *   navigates within the same [AppNavHost].
 * - External launch: something outside the Compose graph that has no `NavController` to call —
 *   today just `SniCheckerService`'s notification tap `PendingIntent` — builds an [intentForRoute]
 *   Intent to open a specific route directly. Since this activity is `singleTop`, that Intent is
 *   usually delivered to [onNewIntent] instead of a fresh `onCreate`, and is forwarded into the
 *   existing `NavController`.
 */
class MainActivity : ComponentActivity() {

    private val diagTag = "FoxNetDiag"

    private lateinit var navController: NavHostController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(diagTag, "MAIN_ON_CREATE savedState=" + (savedInstanceState != null))
        val startRoute = intent.getStringExtra(EXTRA_ROUTE) ?: AppRoute.SPLASH
        setContent {
            navController = rememberNavController()
            FptnTheme {
                val light = LocalPalette.current.light
                if (Build.VERSION.SDK_INT >= 35) {
                    LaunchedEffect(light) {
                        val bars = WindowCompat.getInsetsController(window, window.decorView)
                        bars.isAppearanceLightStatusBars = light
                        bars.isAppearanceLightNavigationBars = light
                    }
                }
                AppNavHost(
                    navController = navController,
                    startRoute = startRoute,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Log.i(diagTag, "MAIN_ON_NEW_INTENT")
        setIntent(intent)
        // This activity's `singleTop` launch mode delivers an intentForRoute Intent here
        // (instead of a fresh onCreate) whenever it's already on top, e.g. the app is already
        // open when the SNI-check notification is tapped. Forward the route into the existing
        // NavHost instead of silently dropping it.
        val route = intent.getStringExtra(EXTRA_ROUTE) ?: return
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    override fun onDestroy() {
        Log.i(diagTag, "MAIN_ON_DESTROY changingConfigurations=$isChangingConfigurations")
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_ROUTE = "route"

        /**
         * Intent for launch points outside the Compose graph — with no `NavController` to call
         * directly — to open a specific [AppRoute] (e.g. `SniCheckerService`'s notification tap
         * `PendingIntent`).
         */
        @JvmStatic
        fun intentForRoute(context: Context, route: String): Intent =
            Intent(context, MainActivity::class.java).putExtra(EXTRA_ROUTE, route)
    }
}
