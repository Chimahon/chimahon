package com.arthenica.ffmpegkit

import android.content.Context
import android.net.Uri
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Desktop implementation of the `com.arthenica.ffmpegkit` API backed by the
 * bundled `ffmpeg` / `ffprobe` executables shipped beside `mpv.dll` / `libmpv.so.2`
 * (sharing the exact same FFmpeg dynamic libraries).
 */
object Level {
    const val AV_LOG_STDERR: Int = -16
    const val AV_LOG_QUIET: Int = -8
    const val AV_LOG_PANIC: Int = 0
    const val AV_LOG_FATAL: Int = 8
    const val AV_LOG_ERROR: Int = 16
    const val AV_LOG_WARNING: Int = 24
    const val AV_LOG_INFO: Int = 32
    const val AV_LOG_VERBOSE: Int = 40
    const val AV_LOG_DEBUG: Int = 48
    const val AV_LOG_TRACE: Int = 56
}

enum class LogRedirectionStrategy {
    ALWAYS_PRINT_LOGS,
    PRINT_LOGS_WHEN_NO_CALLBACKS_DEFINED,
    PRINT_LOGS_WHEN_GLOBAL_CALLBACK_NOT_DEFINED,
    PRINT_LOGS_WHEN_SESSION_CALLBACK_NOT_DEFINED,
    NEVER_PRINT_LOGS,
}

class Log(
    val sessionId: Long,
    val level: Int,
    val message: String?,
)

fun interface LogCallback {
    fun apply(log: Log)
}

class Statistics(
    val sessionId: Long,
    val videoFrameNumber: Int = 0,
    val videoFps: Float = 0f,
    val videoQuality: Float = 0f,
    val size: Long = 0L,
    val time: Double = 0.0,
    val bitrate: Double = 0.0,
    val speed: Double = 0.0,
)

fun interface StatisticsCallback {
    fun apply(statistics: Statistics)
}

class ReturnCode(val value: Int) {
    val isValueSuccess: Boolean get() = value == SUCCESS
    val isValueError: Boolean get() = value != SUCCESS && value != CANCEL
    val isValueCancel: Boolean get() = value == CANCEL

    override fun toString(): String = value.toString()

    companion object {
        const val SUCCESS: Int = 0
        const val CANCEL: Int = 255

        @JvmStatic
        fun isSuccess(returnCode: ReturnCode?): Boolean = returnCode != null && returnCode.value == SUCCESS

        @JvmStatic
        fun isCancel(returnCode: ReturnCode?): Boolean = returnCode != null && returnCode.value == CANCEL
    }
}

fun interface FFmpegSessionCompleteCallback {
    fun apply(session: FFmpegSession)
}

fun interface FFprobeSessionCompleteCallback {
    fun apply(session: FFprobeSession)
}

open class AbstractDesktopMediaSession internal constructor(
    val arguments: Array<String>,
    internal val logCallback: LogCallback?,
    internal val statisticsCallback: StatisticsCallback?,
) {
    val sessionId: Long = nextSessionId.incrementAndGet()

    @Volatile
    internal var returnCodeValue: ReturnCode? = null

    @Volatile
    internal var failStackTraceValue: String? = null

    internal val outputBuilder = StringBuilder()
    internal val logsBuilder = StringBuilder()
    internal val cancelled = AtomicBoolean(false)
    internal val activeProcess = AtomicReference<Process?>(null)

    fun getReturnCode(): ReturnCode? = returnCodeValue

    fun getFailStackTrace(): String? = failStackTraceValue

    fun getOutput(): String? = synchronized(outputBuilder) { outputBuilder.toString() }

    @JvmOverloads
    fun getAllLogsAsString(waitTimeout: Int = 0): String = synchronized(logsBuilder) { logsBuilder.toString() }

    fun cancel() {
        cancelled.set(true)
        activeProcess.get()?.let { proc ->
            runCatching { proc.destroy() }
            runCatching { proc.destroyForcibly() }
        }
    }

    internal fun appendOutput(line: String) {
        synchronized(outputBuilder) {
            if (outputBuilder.isNotEmpty()) outputBuilder.append('\n')
            outputBuilder.append(line)
        }
    }

    internal fun appendLog(line: String, level: Int) {
        synchronized(logsBuilder) {
            if (logsBuilder.isNotEmpty()) logsBuilder.append('\n')
            logsBuilder.append(line)
        }
        runCatching { logCallback?.apply(Log(sessionId, level, line)) }
    }

    companion object {
        private val nextSessionId = AtomicLong(0L)
    }
}

class FFmpegSession private constructor(
    arguments: Array<String>,
    internal val completeCallback: FFmpegSessionCompleteCallback?,
    logCallback: LogCallback?,
    statisticsCallback: StatisticsCallback?,
) : AbstractDesktopMediaSession(arguments, logCallback, statisticsCallback) {

    companion object {
        @JvmStatic
        @JvmOverloads
        fun create(
            arguments: Array<String>,
            completeCallback: FFmpegSessionCompleteCallback? = null,
            logCallback: LogCallback? = null,
            statisticsCallback: StatisticsCallback? = null,
            logRedirectionStrategy: LogRedirectionStrategy = LogRedirectionStrategy.NEVER_PRINT_LOGS,
        ): FFmpegSession = FFmpegSession(arguments, completeCallback, logCallback, statisticsCallback)
    }
}

class FFprobeSession private constructor(
    arguments: Array<String>,
    internal val completeCallback: FFprobeSessionCompleteCallback?,
    logCallback: LogCallback?,
) : AbstractDesktopMediaSession(arguments, logCallback, null) {

    companion object {
        @JvmStatic
        @JvmOverloads
        fun create(
            arguments: Array<String>,
            completeCallback: FFprobeSessionCompleteCallback? = null,
            logCallback: LogCallback? = null,
            logRedirectionStrategy: LogRedirectionStrategy = LogRedirectionStrategy.NEVER_PRINT_LOGS,
        ): FFprobeSession = FFprobeSession(arguments, completeCallback, logCallback)
    }
}

object FFmpegKit {
    @JvmStatic
    @JvmOverloads
    fun executeWithArgumentsAsync(
        arguments: Array<String>,
        completeCallback: FFmpegSessionCompleteCallback? = null,
        logCallback: LogCallback? = null,
        statisticsCallback: StatisticsCallback? = null,
    ): FFmpegSession {
        val session = FFmpegSession.create(arguments, completeCallback, logCallback, statisticsCallback)
        DesktopFfmpegProcess.submit {
            FFmpegKitConfig.ffmpegExecute(session)
            runCatching { completeCallback?.apply(session) }
        }
        return session
    }
}

object FFprobeKit {
    @JvmStatic
    fun executeWithArgumentsAsync(
        arguments: Array<String>,
        completeCallback: FFprobeSessionCompleteCallback?,
    ): FFprobeSession = executeWithArgumentsAsync(arguments, completeCallback, null)

    @JvmStatic
    fun executeWithArgumentsAsync(
        arguments: Array<String>,
        completeCallback: FFprobeSessionCompleteCallback?,
        logCallback: LogCallback?,
    ): FFprobeSession {
        val session = FFprobeSession.create(arguments, completeCallback, logCallback)
        DesktopFfmpegProcess.submit {
            FFmpegKitConfig.ffprobeExecute(session)
            runCatching { completeCallback?.apply(session) }
        }
        return session
    }
}

object FFmpegKitConfig {
    @JvmStatic
    fun ffmpegExecute(session: FFmpegSession) {
        DesktopFfmpegProcess.run(executableName = "ffmpeg", session = session, parseStats = true)
    }

    @JvmStatic
    fun ffprobeExecute(session: FFprobeSession) {
        DesktopFfmpegProcess.run(executableName = "ffprobe", session = session, parseStats = false)
    }

    @JvmStatic
    fun getSafParameter(context: Context?, uri: Uri?, openMode: String?): String? = uri?.path

    @JvmStatic
    fun getSafParameterForRead(context: Context?, uri: Uri?): String? = uri?.path

    /**
     * Shell-style argument tokenizer matching FFmpegKit's `parseArguments` semantics
     * (single-quoted, double-quoted, and backslash-escaped tokens).
     */
    @JvmStatic
    fun parseArguments(command: String?): Array<String> {
        if (command.isNullOrBlank()) return emptyArray()
        val result = ArrayList<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        var hasToken = false
        var i = 0
        while (i < command.length) {
            val ch = command[i]
            when {
                inSingle -> {
                    if (ch == '\'') {
                        inSingle = false
                    } else {
                        current.append(ch)
                    }
                    hasToken = true
                }
                inDouble -> {
                    if (ch == '"') {
                        inDouble = false
                    } else if (ch == '\\' && i + 1 < command.length) {
                        val next = command[i + 1]
                        if (next == '"' || next == '\\' || next == '$' || next == '`') {
                            current.append(next)
                            i++
                        } else {
                            current.append(ch)
                        }
                    } else {
                        current.append(ch)
                    }
                    hasToken = true
                }
                ch == '\'' -> {
                    inSingle = true
                    hasToken = true
                }
                ch == '"' -> {
                    inDouble = true
                    hasToken = true
                }
                ch == '\\' && i + 1 < command.length -> {
                    current.append(command[++i])
                    hasToken = true
                }
                ch.isWhitespace() -> {
                    if (hasToken) {
                        result.add(current.toString())
                        current.setLength(0)
                        hasToken = false
                    }
                }
                else -> {
                    current.append(ch)
                    hasToken = true
                }
            }
            i++
        }
        if (hasToken) {
            result.add(current.toString())
        }
        return result.toTypedArray()
    }
}

private object DesktopFfmpegProcess {
    private val isWindows = System.getProperty("os.name", "").lowercase().contains("win")
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "desktop-ffmpeg").apply { isDaemon = true }
    }
    private val timeRegex = Regex("""time=(\d+):(\d+):(\d+(?:\.\d+)?)""")
    private val sizeRegex = Regex("""size=\s*(\d+)(kB|KiB|MB|MiB|B)?""", RegexOption.IGNORE_CASE)
    private val fpsRegex = Regex("""fps=\s*(\d+(?:\.\d+)?)""")
    private val speedRegex = Regex("""speed=\s*(\d+(?:\.\d+)?)x""")

    fun submit(task: () -> Unit) {
        executor.execute(task)
    }

    fun resolveExecutable(name: String): String {
        val fileName = if (isWindows) "$name.exe" else name
        val searchDirs = LinkedHashSet<File>()
        System.getProperty("java.library.path")
            ?.split(File.pathSeparatorChar)
            ?.filter { it.isNotBlank() }
            ?.forEach { searchDirs.add(File(it)) }
        searchDirs.add(File("native"))
        searchDirs.add(File("build/mpv-desktop"))
        for (dir in searchDirs) {
            val candidate = File(dir, fileName)
            if (candidate.isFile) {
                if (!isWindows && !candidate.canExecute()) {
                    runCatching { candidate.setExecutable(true) }
                }
                return candidate.absolutePath
            }
        }
        return fileName
    }

    fun run(executableName: String, session: AbstractDesktopMediaSession, parseStats: Boolean) {
        if (session.cancelled.get()) {
            session.returnCodeValue = ReturnCode(ReturnCode.CANCEL)
            return
        }
        val exe = resolveExecutable(executableName)
        val cmd = ArrayList<String>(session.arguments.size + 1)
        cmd.add(exe)
        cmd.addAll(session.arguments)

        try {
            val pb = ProcessBuilder(cmd)
            pb.redirectErrorStream(false)
            val exeParent = File(exe).parentFile
            if (exeParent != null && exeParent.isDirectory) {
                val env = pb.environment()
                if (isWindows) {
                    val pathKey = env.keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"
                    val existing = env[pathKey].orEmpty()
                    env[pathKey] = exeParent.absolutePath + File.pathSeparator + existing
                } else {
                    val existing = env["LD_LIBRARY_PATH"].orEmpty()
                    env["LD_LIBRARY_PATH"] = if (existing.isBlank()) {
                        exeParent.absolutePath
                    } else {
                        exeParent.absolutePath + File.pathSeparator + existing
                    }
                }
            }

            val process = pb.start()
            session.activeProcess.set(process)
            if (session.cancelled.get()) {
                process.destroyForcibly()
                session.returnCodeValue = ReturnCode(ReturnCode.CANCEL)
                return
            }

            val stdoutReader = Thread({
                runCatching {
                    BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            session.appendOutput(line)
                            session.appendLog(line, Level.AV_LOG_INFO)
                        }
                    }
                }
            }, "desktop-$executableName-out").apply { isDaemon = true; start() }

            val stderrReader = Thread({
                runCatching {
                    BufferedReader(InputStreamReader(process.errorStream, StandardCharsets.UTF_8)).use { reader ->
                        val lineBuf = StringBuilder()
                        while (true) {
                            val chInt = reader.read()
                            if (chInt == -1) {
                                if (lineBuf.isNotEmpty()) {
                                    handleStderrLine(session, lineBuf.toString(), parseStats)
                                }
                                break
                            }
                            val ch = chInt.toChar()
                            if (ch == '\r' || ch == '\n') {
                                if (lineBuf.isNotEmpty()) {
                                    handleStderrLine(session, lineBuf.toString(), parseStats)
                                    lineBuf.setLength(0)
                                }
                            } else {
                                lineBuf.append(ch)
                            }
                        }
                    }
                }
            }, "desktop-$executableName-err").apply { isDaemon = true; start() }

            val exitCode = process.waitFor()
            stdoutReader.join(2_000L)
            stderrReader.join(2_000L)
            session.returnCodeValue = if (session.cancelled.get()) {
                ReturnCode(ReturnCode.CANCEL)
            } else {
                ReturnCode(exitCode)
            }
        } catch (t: Throwable) {
            session.failStackTraceValue = t.stackTraceToString()
            session.appendLog(t.message ?: t.toString(), Level.AV_LOG_ERROR)
            session.returnCodeValue = if (session.cancelled.get()) {
                ReturnCode(ReturnCode.CANCEL)
            } else {
                ReturnCode(1)
            }
        } finally {
            session.activeProcess.set(null)
        }
    }

    private fun handleStderrLine(
        session: AbstractDesktopMediaSession,
        line: String,
        parseStats: Boolean,
    ) {
        val level = inferLogLevel(line)
        session.appendLog(line, level)
        if (!parseStats || session.statisticsCallback == null) return
        val timeMatch = timeRegex.find(line) ?: return
        val hours = timeMatch.groupValues[1].toDoubleOrNull() ?: 0.0
        val minutes = timeMatch.groupValues[2].toDoubleOrNull() ?: 0.0
        val seconds = timeMatch.groupValues[3].toDoubleOrNull() ?: 0.0
        val timeMs = ((hours * 3600.0) + (minutes * 60.0) + seconds) * 1000.0
        val sizeBytes = sizeRegex.find(line)?.let { m ->
            val raw = m.groupValues[1].toLongOrNull() ?: 0L
            when (m.groupValues[2].lowercase()) {
                "kb", "kib" -> raw * 1024L
                "mb", "mib" -> raw * 1024L * 1024L
                else -> raw
            }
        } ?: 0L
        val fps = fpsRegex.find(line)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        val speed = speedRegex.find(line)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        runCatching {
            session.statisticsCallback.apply(
                Statistics(
                    sessionId = session.sessionId,
                    videoFps = fps,
                    size = sizeBytes,
                    time = timeMs,
                    speed = speed,
                ),
            )
        }
    }

    private fun inferLogLevel(line: String): Int {
        val lower = line.lowercase()
        return when {
            "error" in lower || "failed" in lower || "invalid" in lower || "unable to" in lower -> Level.AV_LOG_ERROR
            "warning" in lower -> Level.AV_LOG_WARNING
            else -> Level.AV_LOG_INFO
        }
    }
}
