package fr.outadoc.justchatting.utils.logging

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ReportUnhandledExceptionHook
import kotlin.native.setUnhandledExceptionHook

@OptIn(ExperimentalNativeApi::class)
internal actual fun installUncaughtExceptionHandler(onCrash: (Throwable) -> Unit) {
    var previousHook: ReportUnhandledExceptionHook? = null
    previousHook =
        setUnhandledExceptionHook { throwable ->
            onCrash(throwable)
            // Chain to the previous hook; Kotlin/Native terminates the app after this returns.
            previousHook?.invoke(throwable)
        }
}
