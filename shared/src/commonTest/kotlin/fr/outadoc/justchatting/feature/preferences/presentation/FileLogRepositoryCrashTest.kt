package fr.outadoc.justchatting.feature.preferences.presentation

import fr.outadoc.justchatting.utils.core.DispatchersProvider
import fr.outadoc.justchatting.utils.logging.CrashRecorder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class FileLogRepositoryCrashTest {
    private val fileSystem = FakeFileSystem()
    private val logsDirectory = "/logs".toPath()
    private val logFilePath = logsDirectory / "app.log"
    private val crashFilePath = logsDirectory / "last-crash.txt"

    private val clock =
        object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(1_767_052_800_000)
        }

    private val crashRecorder =
        CrashRecorder(
            crashFilePath = crashFilePath,
            fileSystem = fileSystem,
            clock = clock,
            appVersionNameProvider =
                object : AppVersionNameProvider {
                    override val appVersionName: String = "1.2.3"
                },
        )

    private fun repository(dispatcher: CoroutineDispatcher) =
        FileLogRepository(
            logFilePath = logFilePath,
            dumpDirectory = logsDirectory,
            fileSystem = fileSystem,
            crashRecorder = crashRecorder,
            dispatchersProvider =
                object : DispatchersProvider {
                    override val io = dispatcher
                    override val default = dispatcher
                },
            clock = clock,
        )

    private fun writeLog(text: String) {
        fileSystem.createDirectories(logsDirectory)
        fileSystem.write(logFilePath) { writeUtf8(text) }
    }

    @Test
    fun `no crash recorded means nothing to read`() {
        assertNull(crashRecorder.readLastCrash())
    }

    @Test
    fun `recorded crash includes time, version and stack trace`() {
        crashRecorder.recordCrash(IllegalStateException("boom"))

        val crash = crashRecorder.readLastCrash()!!
        assertTrue(crash.startsWith("Crashed at: 2025-12-30T00:00:00Z\nApp version: 1.2.3\n\n"))
        assertTrue("IllegalStateException: boom" in crash)
    }

    @Test
    fun `a newer crash replaces the previous one`() {
        crashRecorder.recordCrash(IllegalStateException("first"))
        crashRecorder.recordCrash(IllegalArgumentException("second"))

        val crash = crashRecorder.readLastCrash()!!
        assertTrue("second" in crash)
        assertTrue("first" !in crash)
    }

    @Test
    fun `export is unchanged when there is no crash`() =
        runTest {
            writeLog("line 1\nline 2\n")

            val result = repository(StandardTestDispatcher(testScheduler)).exportLogs()

            assertIs<LogExportResult.CopyToClipboard>(result)
            assertEquals("line 1\nline 2\n", result.text)
        }

    @Test
    fun `export puts the last crash ahead of the logs`() =
        runTest {
            crashRecorder.recordCrash(IllegalStateException("boom"))
            writeLog("line 1\n")

            val result = repository(StandardTestDispatcher(testScheduler)).exportLogs()

            assertIs<LogExportResult.CopyToClipboard>(result)
            val text = result.text
            assertTrue(text.startsWith("===== Last crash =====\nCrashed at: "))
            assertTrue("IllegalStateException: boom" in text)
            assertTrue(text.endsWith("\n\n===== Current session logs =====\nline 1\n"))
        }
}
