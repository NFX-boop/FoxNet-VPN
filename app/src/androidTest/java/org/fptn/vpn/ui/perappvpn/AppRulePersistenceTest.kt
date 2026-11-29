package com.foxnet.app.ui.perappvpn

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.foxnet.app.database.AppDatabase
import com.foxnet.app.database.entity.AppInfoEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppRulePersistenceTest {
    private lateinit var db: AppDatabase

    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    }

    @After fun close() { db.close() }

    @Test fun replacesBothFlagsIncludingHiddenApps() {
        db.appInfoDAO().insert(AppInfoEntity.of("old", true, false))
        val visible = AppInfo("visible").apply { isAllowed = true }
        val hidden = AppInfo("hidden").apply { isSystemApp = true; isDisallowed = true }
        val snapshot = AppRulePersistence.snapshot(listOf(visible, hidden))
        visible.isAllowed = false // A later click must not mutate this queued snapshot.
        hidden.isDisallowed = false
        AppRulePersistence.replaceAll(db, snapshot)
        val saved = db.appInfoDAO().getAll().associateBy { it.packageName }
        assertEquals(setOf("visible", "hidden"), saved.keys)
        assertTrue(saved.getValue("visible").isAllowed)
        assertFalse(saved.getValue("visible").isDisallowed)
        assertFalse(saved.getValue("hidden").isAllowed)
        assertTrue(saved.getValue("hidden").isDisallowed)
    }

    @Test fun failedInsertRollsBackDeleteAndPartialInsert() {
        db.appInfoDAO().insert(AppInfoEntity.of("previous", true, true))
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_rule BEFORE INSERT ON app_info " +
                "WHEN NEW.package_name = 'reject' BEGIN SELECT RAISE(ABORT, 'test'); END"
        )
        try {
            AppRulePersistence.replaceAll(db, listOf(
                AppInfoEntity.of("first", false, true), AppInfoEntity.of("reject", true, false)
            ))
            fail("Expected insert to fail")
        } catch (_: android.database.sqlite.SQLiteException) {
            // Expected: the entire replacement must be rolled back.
        }
        val saved = db.appInfoDAO().getAll()
        assertEquals(1, saved.size)
        assertEquals("previous", saved.single().packageName)
        assertTrue(saved.single().isAllowed)
        assertTrue(saved.single().isDisallowed)
    }
}
