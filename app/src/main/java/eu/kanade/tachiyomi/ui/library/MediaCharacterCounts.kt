package eu.kanade.tachiyomi.ui.library

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Derived metadata only. Never retain the recognized page, subtitle or novel text. */
internal object MediaCharacterCounts {
    private val database by lazy {
        object : SQLiteOpenHelper(Injekt.get<Application>(), "library-character-counts.db", null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE counts(
                        kind TEXT NOT NULL, title TEXT NOT NULL, part TEXT NOT NULL, characters INTEGER NOT NULL,
                        PRIMARY KEY(kind, title, part)) WITHOUT ROWID""",
                )
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
    }

    // Called on the OCR, subtitle or reader worker. Updating the same page must not double count.
    fun record(kind: String, title: String, part: String, count: Int) {
        try {
            database.writableDatabase.execSQL(
                "INSERT OR REPLACE INTO counts(kind, title, part, characters) VALUES (?, ?, ?, ?)",
                arrayOf<Any>(kind, title, part, count),
            )
        } catch (_: SQLiteException) {
            // The auxiliary index must never interrupt reading or cache writes.
        }
    }

    fun totals(kind: String): Map<String, Long> = try {
        database.readableDatabase.rawQuery(
            "SELECT title, sum(characters) FROM counts WHERE kind = ? GROUP BY title",
            arrayOf(kind),
        ).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) put(cursor.getString(0), cursor.getLong(1))
            }
        }
    } catch (_: SQLiteException) {
        emptyMap()
    }
}

internal fun String.readingCharacters(): Int {
    var count = 0
    var i = 0
    while (i < length) {
        val cp = codePointAt(i)
        if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) count++
        i += Character.charCount(cp)
    }
    return count
}

internal fun Long?.sortCount(ascending: Boolean): Long = this ?: if (ascending) Long.MAX_VALUE else Long.MIN_VALUE
