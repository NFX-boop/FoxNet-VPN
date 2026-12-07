package com.foxnet.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.foxnet.app.enums.ConnectionState
import com.foxnet.app.services.tile.FptnTileService
import com.foxnet.app.services.snichecker.SniCheckerService
import com.foxnet.app.services.snichecker.SniCheckerServiceState
import java.io.File

internal object ApkInstall {
    fun vpnIdle(): Boolean =
        FptnTileService.getServiceStateMutableLiveData().value == ConnectionState.DISCONNECTED &&
            SniCheckerService.getStaticState() != SniCheckerServiceState.ACTIVE

    // Called on main, only after an explicit click and successful verification.
    // The system installer independently checks the APK and requests user consent.
    fun launch(context: Context, file: File) {
        check(vpnIdle()) { "VPN not disconnected" }
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
