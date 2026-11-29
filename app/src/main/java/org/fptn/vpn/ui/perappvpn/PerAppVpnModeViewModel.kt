/*
 * FPTN Android Client
 * Copyright (C) 2026  Skokov Stanislav, Enin Sergey
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Website: https://fptn.org
 */

package com.foxnet.app.ui.perappvpn

import android.app.Application
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.elvishew.xlog.XLog
import com.foxnet.app.database.AppDatabase
import com.foxnet.app.enums.PerAppVpnMode
import com.foxnet.app.utils.AppExclusion
import com.foxnet.app.utils.SharedPrefUtils

class PerAppVpnModeViewModel(application: Application) : AndroidViewModel(application) {
    companion object {
        private const val TAG = "PerAppVpnModeViewModel"
        private val storage = AppRuleWriteQueue()
    }

    val perAppVpnModeMutableLiveData = MutableLiveData(SharedPrefUtils.getPerAppVPNMode(application))
    val appListMutableLiveData = MutableLiveData<List<AppInfo>>(emptyList())
    val loading = MutableLiveData(true)
    val loadFailed = MutableLiveData(false)
    val pendingSaves = MutableLiveData(0)
    val saveFailed = MutableLiveData(false)

    private val appDatabase = AppDatabase.getInstance(application)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var allLoadedApps: List<AppInfo> = emptyList()
    private var loadInProgress = false
    var showSystemApps: Boolean = SharedPrefUtils.getShowSystemApps(application)
        private set

    // Screen calls these methods on main. Publish the mode synchronously, avoiding a stale
    // postValue window between choosing a mode and tapping an app.
    fun setPerAppVpnMode(perAppVpnMode: PerAppVpnMode) {
        SharedPrefUtils.savePerAppVPNMode(getApplication(), perAppVpnMode)
        perAppVpnModeMutableLiveData.value = perAppVpnMode
    }

    fun setShowSystemApps(show: Boolean) {
        showSystemApps = show
        SharedPrefUtils.saveShowSystemApps(getApplication(), show)
        publishApps()
    }

    private fun publishApps() {
        appListMutableLiveData.value = allLoadedApps.filter { showSystemApps || !it.isSystemApp }
    }

    fun loadInstalledApps(pm: PackageManager) {
        if (loadInProgress || (pendingSaves.value ?: 0) > 0 || saveFailed.value == true) return
        loadInProgress = true
        loading.value = true
        loadFailed.value = false
        viewModelScope.launch {
            try {
                val apps = withContext(storage.dispatcher) {
                    val savedAppsMap = appDatabase.appInfoDAO().getAll().associateBy { it.packageName }
                    val application = getApplication<Application>()
                    val exclusion = AppExclusion(application)
                    application.packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
                        .filterNot { it.packageName.equals(application.packageName, ignoreCase = true) }
                        .map { info ->
                            AppInfo(info.packageName).apply {
                                savedAppsMap[info.packageName]?.let { saved ->
                                    isAllowed = saved.isAllowed
                                    isDisallowed = saved.isDisallowed
                                }
                                icon = info.loadIcon(pm)
                                label = info.loadLabel(pm).toString()
                                isSystemApp = pm.getLaunchIntentForPackage(info.packageName) == null
                                isForcedExcluded = exclusion.isExcluded(info.packageName)
                            }
                        }
                }
                allLoadedApps = apps
                publishApps()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                XLog.tag(TAG).e("Could not load installed application rules")
                loadFailed.value = true
            } finally {
                loading.value = false
                loadInProgress = false
            }
        }
    }

    fun toggleApp(app: AppInfo, displayedMode: PerAppVpnMode) {
        if (loading.value == true || loadFailed.value == true || app.isForcedExcluded ||
            allLoadedApps.none { it === app } || perAppVpnModeMutableLiveData.value != displayedMode) return
        when (displayedMode) {
            PerAppVpnMode.ONLY_ALLOWED -> app.isAllowed = !app.isAllowed
            PerAppVpnMode.EXCEPT_DISALLOWED -> app.isDisallowed = !app.isDisallowed
            else -> return
        }
        saveSelectedApps()
    }

    fun saveSelectedApps() {
        if (loading.value == true || loadFailed.value == true || allLoadedApps.isEmpty()) return
        val mode = perAppVpnModeMutableLiveData.value
        if (mode != PerAppVpnMode.EXCEPT_DISALLOWED && mode != PerAppVpnMode.ONLY_ALLOWED) return

        // Capture BOTH mode flags for every installed app on main, including hidden system apps.
        // Never hand mutable AppInfo objects to a background writer.
        val snapshot = AppRulePersistence.snapshot(allLoadedApps)
        pendingSaves.value = (pendingSaves.value ?: 0) + 1
        storage.enqueue(
            write = { AppRulePersistence.replaceAll(appDatabase, snapshot) },
            completed = { success ->
                mainHandler.post {
                    pendingSaves.value = ((pendingSaves.value ?: 1) - 1).coerceAtLeast(0)
                    saveFailed.value = !success
                    if (!success) XLog.tag(TAG).e("Could not save application routing rules")
                }
            },
        )
    }
}
