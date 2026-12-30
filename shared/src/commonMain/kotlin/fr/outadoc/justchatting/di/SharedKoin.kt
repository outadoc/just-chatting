package fr.outadoc.justchatting.di

import fr.outadoc.justchatting.utils.koin.KoinCustomLogger
import fr.outadoc.justchatting.utils.logging.CrashRecorder
import fr.outadoc.justchatting.utils.logging.logDebug
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin

public fun startSharedKoin(extraBuilder: (KoinApplication.() -> Unit) = {}): KoinApplication {
    logDebug<KoinApplication> { "Setting up Koin modules" }
    return startKoin {
        logger(KoinCustomLogger)
        extraBuilder()
        modules(
            sharedModule,
            platformModule,
        )
    }.also { koinApp ->
        // Done here so every platform records crashes from as early as possible.
        koinApp.koin.get<CrashRecorder>().install()
    }
}
