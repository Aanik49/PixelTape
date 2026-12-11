package com.pixeltape.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Single owner of recorder status so the UI, notification and tile never disagree. */
object RecorderState {
    enum class Phase { IDLE, COUNTDOWN, RECORDING, PAUSED, SHOT }

    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError

    internal fun setPhase(value: Phase) { _phase.value = value }
    internal fun setError(message: String?) { _lastError.value = message }
}
