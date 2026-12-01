package com.hellobutler.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import okhttp3.MediaType.Companion.toMediaType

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

    private val api: BackendApi = createApi()

    init {
        check()
    }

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
            } catch (_: Exception) {
                _state.value = ConnectivityState.Unavailable
            } finally {
                checkJob = null
            }
        }
    }

    private fun createApi(): BackendApi {
        val baseUrl = BuildConfig.BACKEND_BASE_URL
        require(baseUrl.endsWith("/")) { "BACKEND_BASE_URL must end with /" }
        val json = Json { ignoreUnknownKeys = true }
        val retrofit = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(OkHttpClient.Builder().build())
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        return retrofit.create(BackendApi::class.java)
    }
}
