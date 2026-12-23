package fr.outadoc.justchatting.utils.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * The lifecycle of whatever hosts the app's navigation (the activity or window), as opposed to
 * [LocalLifecycleOwner], which inside a nav entry is that entry's own lifecycle and gets paused
 * as soon as the entry is navigated away from or popped.
 *
 * Null outside of a navigation host, in which case [LocalLifecycleOwner] already is the host.
 */
internal val LocalHostLifecycleOwner: ProvidableCompositionLocal<LifecycleOwner?> =
    staticCompositionLocalOf { null }

@Composable
internal fun currentHostLifecycleOwner(): LifecycleOwner = LocalHostLifecycleOwner.current ?: LocalLifecycleOwner.current

@Composable
internal fun OnLifecycleEvent(
    lifecycleOwner: LifecycleOwner = LocalLifecycleOwner.current,
    onEvent: (event: Lifecycle.Event) -> Unit,
) {
    val eventHandler = rememberUpdatedState(onEvent)
    val lifecycleOwner = rememberUpdatedState(lifecycleOwner)

    DisposableEffect(lifecycleOwner.value) {
        val lifecycle = lifecycleOwner.value.lifecycle
        val observer =
            LifecycleEventObserver { _, event ->
                eventHandler.value(event)
            }

        lifecycle.addObserver(observer)

        onDispose {
            lifecycle.removeObserver(observer)
        }
    }
}

@Composable
internal fun OnLifecycleEvent(
    lifecycleOwner: LifecycleOwner = LocalLifecycleOwner.current,
    onPause: () -> Unit = {},
    onCreate: () -> Unit = {},
    onStart: () -> Unit = {},
    onResume: () -> Unit = {},
    onStop: () -> Unit = {},
    onDestroy: () -> Unit = {},
) {
    OnLifecycleEvent(lifecycleOwner = lifecycleOwner) { event ->
        when (event) {
            Lifecycle.Event.ON_PAUSE -> {
                onPause()
            }

            Lifecycle.Event.ON_CREATE -> {
                onCreate()
            }

            Lifecycle.Event.ON_START -> {
                onStart()
            }

            Lifecycle.Event.ON_RESUME -> {
                onResume()
            }

            Lifecycle.Event.ON_STOP -> {
                onStop()
            }

            Lifecycle.Event.ON_DESTROY -> {
                onDestroy()
            }

            Lifecycle.Event.ON_ANY -> {}
        }
    }
}
