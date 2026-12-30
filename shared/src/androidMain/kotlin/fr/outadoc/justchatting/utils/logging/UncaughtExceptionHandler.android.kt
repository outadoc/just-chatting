package fr.outadoc.justchatting.utils.logging

internal actual fun installUncaughtExceptionHandler(onCrash: (Throwable) -> Unit) {
    val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        onCrash(throwable)
        // Chain to the previous handler, which is what actually reports and kills the process.
        previousHandler?.uncaughtException(thread, throwable)
    }
}
