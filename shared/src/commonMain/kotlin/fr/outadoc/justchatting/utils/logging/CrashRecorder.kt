package fr.outadoc.justchatting.utils.logging

import fr.outadoc.justchatting.feature.preferences.presentation.AppVersionNameProvider
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use
import kotlin.time.Clock

/**
 * Keeps the most recent uncaught exception on disk, so it survives the crash and the next
 * launch (which truncates the regular log file, see [FileLogStrategy]) and can be attached
 * to the next log export by
 * [fr.outadoc.justchatting.feature.preferences.presentation.FileLogRepository].
 *
 * Only one crash is kept: each new crash overwrites [crashFilePath].
 */
internal class CrashRecorder(
    private val crashFilePath: Path,
    private val fileSystem: FileSystem,
    private val clock: Clock,
    private val appVersionNameProvider: AppVersionNameProvider,
) {
    private var isInstalled = false

    /** Registers the platform's uncaught exception hook. Safe to call more than once. */
    fun install() {
        if (isInstalled) return
        isInstalled = true
        installUncaughtExceptionHandler(::recordCrash)
    }

    /**
     * Writes [throwable] to disk synchronously: this runs while the process is going down,
     * so there's no time to hand it off to a background writer.
     */
    fun recordCrash(throwable: Throwable) {
        try {
            val report =
                buildString {
                    appendLine("Crashed at: ${clock.now()}")
                    appendLine("App version: ${appVersionNameProvider.appVersionName ?: "unknown"}")
                    appendLine()
                    append(throwable.stackTraceToString().take(MAX_STACK_TRACE_CHARS))
                }

            crashFilePath.parent?.let { parent ->
                fileSystem.createDirectories(parent, mustCreate = false)
            }

            fileSystem.sink(crashFilePath, mustCreate = false).buffer().use { sink ->
                sink.writeUtf8(report)
            }
        } catch (_: Throwable) {
            // Never let the crash recorder hide the original crash.
        }
    }

    /** The last recorded crash report, or null if the app hasn't crashed (or it can't be read). */
    fun readLastCrash(): String? =
        try {
            if (fileSystem.exists(crashFilePath)) {
                fileSystem.source(crashFilePath).buffer().use { source -> source.readUtf8() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }

    private companion object {
        // A StackOverflowError can produce a huge trace; the top is what matters.
        const val MAX_STACK_TRACE_CHARS = 100_000
    }
}

/**
 * Registers [onCrash] to be called with any uncaught exception, before the platform's own
 * handling (which usually terminates the app) runs.
 */
internal expect fun installUncaughtExceptionHandler(onCrash: (Throwable) -> Unit)
