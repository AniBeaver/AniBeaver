package org.anibeaver.anibeaver.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

class AuthCodeStorage internal constructor(private val readToken: suspend () -> String?) {
    constructor(context: Any?) : this({ tokenStore("org.anibeaver.anibeaver", "anilist", context).load() })

    private class TokenState(val token: String?)

    private val state = MutableStateFlow(TokenState(null))

    var accessToken: String?
        get() = state.value.token
        set(value) { state.value = TokenState(value) }

    internal suspend fun loadStoredToken() {
        val before = state.value
        if (before.token != null) return
        val storedToken = withContext(Dispatchers.IO) { readToken() }
        // A logout or another token update during the read takes precedence.
        if (storedToken != null) state.compareAndSet(before, TokenState(storedToken))
    }
}