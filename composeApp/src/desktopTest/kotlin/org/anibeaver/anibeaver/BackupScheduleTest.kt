package org.anibeaver.anibeaver

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.anibeaver.anibeaver.core.SettingsStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BackupScheduleTest {
    @Test
    fun intervalChangeReplacesTheArmedDelayWithoutWaitingForItsDeadline() = runBlocking {
        val root = Files.createTempDirectory("anibeaver-schedule-")
        val store = SettingsStore { root.toFile() }
        try {
            withTimeout(5_000) {
                val intervals = snapshotFlow { store.settings.backupIntervalMinutes }
                val delays = Channel<Pair<Long, CompletableDeferred<Unit>>>(Channel.UNLIMITED)
                val backups = Channel<Unit>(Channel.UNLIMITED)
                val schedule = launch {
                    runPeriodicBackups(intervals, wait = { millis ->
                        val deadline = CompletableDeferred<Unit>()
                        delays.send(millis to deadline)
                        deadline.await()
                    }) { backups.send(Unit) }
                }
                val (originalDelay, originalDeadline) = delays.receive()
                assertEquals(480_000L, originalDelay)
                store.updateSettings { it.copy(backupIntervalMinutes = 2) }.await().getOrThrow()
                val (replacementDelay, replacementDeadline) = delays.receive()
                assertEquals(120_000L, replacementDelay)
                originalDeadline.complete(Unit)
                assertTrue(backups.tryReceive().isFailure)
                replacementDeadline.complete(Unit)
                backups.receive()
                schedule.cancel()
            }
        } finally {
            store.shutdown()
            root.toFile().deleteRecursively()
        }
        Unit
    }
}
