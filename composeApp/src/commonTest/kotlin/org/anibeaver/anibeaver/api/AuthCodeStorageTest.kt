package org.anibeaver.anibeaver.api

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AuthCodeStorageTest {
    @Test
    fun credentialReadCannotUndoLogout() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val pending = CompletableDeferred<String?>()
        val storage = AuthCodeStorage {
            started.complete(Unit)
            pending.await()
        }
        val load = launch { storage.loadStoredToken() }
        started.await()
        storage.accessToken = null
        pending.complete("stale-fixture")
        load.join()
        assertNull(storage.accessToken)
    }

    @Test
    fun creatingPublicLookupDependenciesDoesNotReadStoredCredentials() {
        var reads = 0
        val storage = AuthCodeStorage {
            reads++
            null
        }

        assertNull(storage.accessToken)
        assertEquals(0, reads)
    }
}
