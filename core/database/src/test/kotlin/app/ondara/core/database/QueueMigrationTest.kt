package app.ondara.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** B1: la migración 5 → 6 añade la cola guardada sin tocar los datos existentes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QueueMigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), OndaraDatabase::class.java)

    @Test fun `de 5 a 6 conserva la biblioteca y crea las tablas de la cola`() {
        helper.createDatabase(DB, 5).use { db ->
            db.execSQL("INSERT INTO songs (id, title, artists, durationSec, explicit) VALUES ('a', 'Uno', '[]', 180, 0)")
            db.execSQL("INSERT INTO favorites (songId, addedAt) VALUES ('a', 10)")
        }
        helper.runMigrationsAndValidate(DB, 6, true).use { db ->
            db.query("SELECT title FROM songs WHERE id = 'a'").use { c -> c.moveToFirst(); assertEquals("Uno", c.getString(0)) }
            db.query("SELECT COUNT(*) FROM favorites").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
            db.execSQL("INSERT INTO queue_items (position, json) VALUES (0, '{}')")
            db.execSQL(
                "INSERT INTO queue_state (id, currentIndex, positionMs, repeatMode, shuffle, originalOrder, contextJson, radio, updatedAt) " +
                    "VALUES (0, 0, 1000, 0, 0, NULL, NULL, 0, 1)",
            )
            db.query("SELECT COUNT(*) FROM queue_items").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        }
    }

    private companion object {
        const val DB = "migracion-test"
    }
}
