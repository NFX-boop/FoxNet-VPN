package com.foxnet.app.ui.perappvpn

import com.foxnet.app.database.AppDatabase
import com.foxnet.app.database.entity.AppInfoEntity

internal object AppRulePersistence {
    /** Replace the same complete installed-app snapshot as before, atomically. */
    fun replaceAll(database: AppDatabase, entities: List<AppInfoEntity>) {
        database.runInTransaction(Runnable {
            val dao = database.appInfoDAO()
            dao.deleteAll()
            dao.insertAll(entities)
        })
    }

    /** Called on the UI thread, before the save is queued. */
    fun snapshot(apps: List<AppInfo>): List<AppInfoEntity> =
        apps.map { AppInfoEntity.of(it.packageName, it.isAllowed, it.isDisallowed) }
}
