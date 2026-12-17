package app.cash.sqldelight.driver.android

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File

/**
 * Desktop replacement for SQLDelight's AndroidSqliteDriver backed by
 * [JdbcSqliteDriver], so upstream `eu.kanade.tachiyomi.di.AppModule` runs
 * unchanged without maintaining a duplicated DI module.
 */
class AndroidSqliteDriver private constructor(
    private val delegate: SqlDriver,
) : SqlDriver by delegate {

    @Suppress("UNUSED_PARAMETER")
    constructor(
        schema: SqlSchema<QueryResult.Value<Unit>>,
        context: Context,
        name: String? = null,
        factory: SupportSQLiteOpenHelper.Factory? = null,
        callback: SupportSQLiteOpenHelper.Callback = Callback(schema),
        cacheSize: Int = 20,
        useNoBackupDirectory: Boolean = false,
        windowSizeBytes: Long? = null,
    ) : this(openDesktopDriver(schema, context, name))

    open class Callback(
        private val schema: SqlSchema<QueryResult.Value<Unit>>,
        private vararg val callbacks: AfterVersion,
    ) : SupportSQLiteOpenHelper.Callback(schema.version.toInt().coerceAtLeast(1)) {
        override fun onCreate(db: SupportSQLiteDatabase) = Unit
        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }
}

private fun openDesktopDriver(
    schema: SqlSchema<QueryResult.Value<Unit>>,
    context: Context,
    name: String?,
): SqlDriver {
    val dbFile = name?.let { File(context.filesDir, it) }
    val firstRun = dbFile == null || !dbFile.exists()
    val url = if (dbFile != null) {
        dbFile.parentFile?.mkdirs()
        "jdbc:sqlite:${dbFile.absolutePath}"
    } else {
        JdbcSqliteDriver.IN_MEMORY
    }
    val driver = JdbcSqliteDriver(url)
    if (firstRun) {
        schema.create(driver)
    }
    driver.execute(null, "PRAGMA foreign_keys = ON", 0)
    driver.execute(null, "PRAGMA journal_mode = WAL", 0)
    driver.execute(null, "PRAGMA synchronous = NORMAL", 0)
    return driver
}
