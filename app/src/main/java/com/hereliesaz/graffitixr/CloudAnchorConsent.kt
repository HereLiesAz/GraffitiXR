package com.hereliesaz.graffitixr

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the artist has allowed ARCore Cloud Anchors, which send visual data of their wall to Google.
 * Off until they say yes (the prompt, or the switch in Settings, both under Google's disclosure).
 */
internal class CloudAnchorConsent private constructor(context: Context) {
    enum class State { UNASKED, ALLOWED, DENIED }

    private val prefs = context.getSharedPreferences("cloud_anchors", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(
        when {
            !prefs.contains(KEY) -> State.UNASKED
            prefs.getBoolean(KEY, false) -> State.ALLOWED
            else -> State.DENIED
        },
    )
    val state: StateFlow<State> = _state.asStateFlow()

    fun set(allowed: Boolean) {
        prefs.edit().putBoolean(KEY, allowed).apply()
        _state.value = if (allowed) State.ALLOWED else State.DENIED
    }

    companion object {
        private const val KEY = "allowed"
        @Volatile private var instance: CloudAnchorConsent? = null

        fun of(context: Context): CloudAnchorConsent = instance ?: synchronized(this) {
            instance ?: CloudAnchorConsent(context.applicationContext).also { instance = it }
        }
    }
}
