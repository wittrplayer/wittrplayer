package com.wittrplayer.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Stores a choice that the user made on a screen, also when the screen closes in the same moment. A plain `launch` belongs to the
 * screen: leaving it cancels what has not been written yet, and the settings even refuse a write whose screen is gone. On a slow
 * phone a setting that was chosen and left at once was lost that way.
 *
 * [store] starts at once and is not cancelled with the scope. The app being ended within the few milliseconds that the write takes
 * is the one thing that can still lose it.
 */
fun CoroutineScope.keep(store: suspend () -> Unit): Job = launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { store() } }

/** [keep] for the choices made on the screen of this view model. */
fun ViewModel.keep(store: suspend () -> Unit): Job = viewModelScope.keep(store)
