package fr.outadoc.justchatting.di

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.jordond.connectivity.Connectivity
import fr.outadoc.justchatting.AppInfo
import fr.outadoc.justchatting.data.db.AppDatabase
import fr.outadoc.justchatting.feature.auth.data.KtorLocalCallbackWebServer
import fr.outadoc.justchatting.feature.auth.data.LocalCallbackWebServer
import fr.outadoc.justchatting.feature.auth.domain.model.OAuthAppCredentials
import fr.outadoc.justchatting.feature.chat.presentation.ChatNotifier
import fr.outadoc.justchatting.feature.chat.presentation.CreateShortcutForChannelUseCase
import fr.outadoc.justchatting.feature.chat.presentation.NoopChatNotifier
import fr.outadoc.justchatting.feature.chat.presentation.NoopCreateShortcutForChannelUseCase
import fr.outadoc.justchatting.feature.preferences.presentation.AppUpdateChecker
import fr.outadoc.justchatting.feature.preferences.presentation.AppVersionNameProvider
import fr.outadoc.justchatting.feature.preferences.presentation.DesktopAppUpdateChecker
import fr.outadoc.justchatting.feature.preferences.presentation.DesktopAppVersionNameProvider
import fr.outadoc.justchatting.feature.preferences.presentation.FileLogRepository
import fr.outadoc.justchatting.feature.preferences.presentation.LogRepository
import fr.outadoc.justchatting.utils.http.BaseHttpClientProvider
import fr.outadoc.justchatting.utils.http.DesktopHttpClientProvider
import fr.outadoc.justchatting.utils.logging.CompositeLogStrategy
import fr.outadoc.justchatting.utils.logging.CrashRecorder
import fr.outadoc.justchatting.utils.logging.FileLogStrategy
import fr.outadoc.justchatting.utils.logging.JvmLogStrategy
import fr.outadoc.justchatting.utils.logging.LogStrategy
import net.harawata.appdirs.AppDirsFactory
import okio.FileSystem
import okio.Path.Companion.toPath
import org.koin.core.module.Module
import org.koin.dsl.module

internal actual val platformModule: Module
    get() =
        module {
            val appDir =
                AppDirsFactory
                    .getInstance()
                    .getUserConfigDir(
                        AppInfo.APP_ID,
                        AppInfo.APP_VERSION,
                        AppInfo.APP_AUTHOR,
                        true,
                    ).toPath()

            val logsDirectory = appDir.resolve("logs")
            val logFilePath = logsDirectory.resolve("app.log")

            single {
                OAuthAppCredentials(
                    clientId = "5anb90p2a94rcgb9w3xw28nhl2ue5y",
                    redirectUri = "https://just-chatting.app/auth/callback.html",
                )
            }

            single<ChatNotifier> { NoopChatNotifier() }
            single<CreateShortcutForChannelUseCase> { NoopCreateShortcutForChannelUseCase() }

            single<SqlDriver> {
                val dbPath = appDir.resolve("database.db").toString()
                JdbcSqliteDriver(
                    url = "jdbc:sqlite:$dbPath",
                    schema = AppDatabase.Schema,
                )
            }

            single<DataStore<Preferences>> {
                PreferenceDataStoreFactory.createWithPath(
                    produceFile = {
                        appDir
                            .resolve("datastore")
                            .resolve("fr.outadoc.justchatting.preferences_pb")
                    },
                )
            }

            single<BaseHttpClientProvider> { DesktopHttpClientProvider(get(), get()) }
            single<LogStrategy> {
                CompositeLogStrategy(
                    listOf(
                        JvmLogStrategy,
                        FileLogStrategy(logFilePath = logFilePath, fileSystem = FileSystem.SYSTEM),
                    ),
                )
            }
            single {
                CrashRecorder(
                    crashFilePath = logsDirectory / "last-crash.txt",
                    fileSystem = FileSystem.SYSTEM,
                    clock = get(),
                    appVersionNameProvider = get(),
                )
            }
            single<LogRepository> {
                FileLogRepository(
                    logFilePath = logFilePath,
                    dumpDirectory = logsDirectory,
                    fileSystem = FileSystem.SYSTEM,
                    crashRecorder = get(),
                    dispatchersProvider = get(),
                    clock = get(),
                )
            }
            single<AppVersionNameProvider> { DesktopAppVersionNameProvider() }
            single<AppUpdateChecker> { DesktopAppUpdateChecker() }
            single<LocalCallbackWebServer> { KtorLocalCallbackWebServer(get(), get()) }
            single<Connectivity> {
                Connectivity {
                    autoStart = true
                }
            }
        }
