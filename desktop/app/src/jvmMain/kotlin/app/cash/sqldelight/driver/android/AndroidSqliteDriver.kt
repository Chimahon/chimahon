package app.cash.sqldelight.driver.android

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.Query
import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.driver.jdbc.ConnectionManager
import app.cash.sqldelight.driver.jdbc.JdbcDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import java.sql.Connection
import java.util.Properties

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

/**
 * Android starts transactions with BEGIN IMMEDIATE. JDBC's deferred BEGIN fails
 * with SQLITE_BUSY, ignoring busy_timeout, when a transaction that has already
 * read tries to write while another connection is writing.
 */
private class ImmediateSqliteDriver(
    private val base: JdbcSqliteDriver,
) : JdbcDriver(), ConnectionManager by base {
    override fun Connection.beginTransaction() {
        prepareStatement("BEGIN IMMEDIATE TRANSACTION").use { it.execute() }
    }

    override fun addListener(vararg queryKeys: String, listener: Query.Listener) =
        base.addListener(*queryKeys, listener = listener)

    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) =
        base.removeListener(*queryKeys, listener = listener)

    override fun notifyListeners(vararg queryKeys: String) = base.notifyListeners(*queryKeys)
}

private fun openDesktopDriver(
    schema: SqlSchema<QueryResult.Value<Unit>>,
    context: Context,
    name: String?,
): SqlDriver {
    val dbFile = File(context.filesDir, requireNotNull(name) { "In-memory databases are not supported" })
    dbFile.parentFile?.mkdirs()
    val url = "jdbc:sqlite:${dbFile.absolutePath}"
    // Connections are opened per thread, so these must be connection properties
    // rather than one-off PRAGMAs.
    val properties = Properties().apply {
        put("synchronous", "NORMAL")
        put("busy_timeout", "60000")
    }
    // As on Android, foreign keys are off here: a migration that recreates a
    // table must not delete the rows that refer to it.
    ImmediateSqliteDriver(JdbcSqliteDriver(url, properties)).use { it.createOrMigrate(schema) }

    properties["foreign_keys"] = "true"
    return ImmediateSqliteDriver(JdbcSqliteDriver(url, properties))
        .also { it.execute(null, "PRAGMA journal_mode = WAL", 0) }
}

/** All or nothing, so closing the app meanwhile cannot leave a half-made database behind. */
private fun SqlDriver.createOrMigrate(schema: SqlSchema<QueryResult.Value<Unit>>) {
    object : TransacterImpl(this) {}.transaction {
        val version = queryLong("PRAGMA user_version")
        when {
            queryLong("SELECT count(*) FROM sqlite_master") == 0L -> schema.create(this@createOrMigrate)
            // Made before desktop recorded the version. The schema has not changed since.
            version == 0L -> Unit
            version < schema.version -> schema.migrate(this@createOrMigrate, version, schema.version)
        }
        execute(null, "PRAGMA user_version = ${maxOf(version, schema.version)}", 0)
    }
}

private fun SqlDriver.queryLong(sql: String): Long =
    executeQuery(null, sql, { cursor ->
        cursor.next()
        QueryResult.Value(cursor.getLong(0)!!)
    }, 0).value
