package fr.outadoc.justchatting.feature.preferences.presentation

import fr.outadoc.justchatting.utils.core.DispatchersProvider
import fr.outadoc.justchatting.utils.logging.CrashRecorder
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.gzip
import okio.use
import kotlin.time.Clock

/**
 * Reads back logs written by [fr.outadoc.justchatting.utils.logging.FileLogStrategy].
 * If the app crashed before, the last crash saved by [CrashRecorder] is put ahead of the logs.
 * Override [exportLogs] and reuse [gzipLogFile] for platforms that need a file handoff
 * instead of the clipboard default.
 */
internal open class FileLogRepository(
    private val logFilePath: Path,
    private val dumpDirectory: Path,
    private val fileSystem: FileSystem,
    private val crashRecorder: CrashRecorder,
    private val dispatchersProvider: DispatchersProvider,
    private val clock: Clock,
) : LogRepository {
    override val isSupported: Boolean = true

    override suspend fun exportLogs(): LogExportResult =
        withContext(dispatchersProvider.io) {
            LogExportResult.CopyToClipboard(
                buildString {
                    append(lastCrashHeader())
                    append(readTailOfLogFile())
                },
            )
        }

    protected fun gzipLogFile(): Path {
        fileSystem.createDirectories(dumpDirectory, mustCreate = false)

        val outPath = dumpDirectory / "${clock.now().toEpochMilliseconds()}.log.gz"

        fileSystem.sink(outPath).gzip().buffer().use { sink ->
            sink.writeUtf8(lastCrashHeader())
            if (fileSystem.exists(logFilePath)) {
                fileSystem.source(logFilePath).buffer().use { source ->
                    source.readAll(sink)
                }
            }
        }

        return outPath
    }

    /**
     * The last crash and a separator before the current session's logs, or an empty string
     * if there's no crash on record, so exports look the same as before in that case.
     */
    private fun lastCrashHeader(): String {
        val lastCrash = crashRecorder.readLastCrash() ?: return ""
        return buildString {
            appendLine("===== Last crash =====")
            appendLine(lastCrash.trimEnd())
            appendLine()
            appendLine("===== Current session logs =====")
        }
    }

    private fun readTailOfLogFile(): String {
        if (!fileSystem.exists(logFilePath)) return ""

        val size = fileSystem.metadata(logFilePath).size ?: 0L

        return fileSystem.source(logFilePath).buffer().use { source ->
            if (size > MAX_CLIPBOARD_BYTES) {
                source.skip(size - MAX_CLIPBOARD_BYTES)
                // The skip almost certainly landed mid-line; drop that partial line.
                source.readUtf8Line()
            }
            source.readUtf8()
        }
    }

    private companion object {
        const val MAX_CLIPBOARD_BYTES = 2_000_000L
    }
}
