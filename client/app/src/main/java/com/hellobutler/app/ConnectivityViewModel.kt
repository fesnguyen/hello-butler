// Checks backend health and readiness for the foundation connectivity surface.
package com.hellobutler.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import retrofit2.HttpException

sealed interface ConnectivityState {
    data object Loading : ConnectivityState
    data object ConnectedReady : ConnectivityState
    data object ConnectedNotReady : ConnectivityState
    data object Unavailable : ConnectivityState
    data object Retrying : ConnectivityState
}

/** Runs one actual health/readiness check and owns the screen's result state. */
class ConnectivityViewModel : ViewModel() {
    private val _state = MutableStateFlow<ConnectivityState>(ConnectivityState.Loading)
    val state: StateFlow<ConnectivityState> = _state.asStateFlow()
    private var checkJob: Job? = null

    private val api = backendApi

    init {
        check()
    }

    /** Run one health and readiness check, including when the user retries. */
    fun check() {
        if (checkJob?.isActive == true) return
        val retrying = _state.value is ConnectivityState.ConnectedReady ||
            _state.value is ConnectivityState.ConnectedNotReady ||
            _state.value is ConnectivityState.Unavailable
        _state.value = if (retrying) ConnectivityState.Retrying else ConnectivityState.Loading
        checkJob = viewModelScope.launch {
            try {
                api.health()
                try {
                    val ready = api.ready()
                    _state.value =
                        if (ready.status == "ready") ConnectivityState.ConnectedReady
                        else ConnectivityState.ConnectedNotReady
                } catch (_: HttpException) {
                    _state.value = ConnectivityState.ConnectedNotReady
                } catch (_: java.io.IOException) {
                    _state.value = ConnectivityState.ConnectedNotReady
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _state.value = ConnectivityState.Unavailable
            } finally {
                checkJob = null
            }
        }
    }
}
