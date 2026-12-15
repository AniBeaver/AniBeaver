package org.anibeaver.anibeaver.ui.modals

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.core.sync.*
import org.anibeaver.anibeaver.ui.AnimeViewModel

@Composable
internal fun AniListLibraryDialog(model: AnimeViewModel, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val http = remember {
        HttpClient(CIO) {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = 25_000 }
        }
    }
    DisposableEffect(http) { onDispose { http.close() } }
    val client = remember(http) { AniListWatchlistClient(http) }
    var credential by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf<LibraryPreview?>(null) }
    var pending by remember { mutableStateOf<Publication?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: AniListWatchlistException) {
                ready = null
                message = when (e.reason) {
                    AniListWatchlistFailure.UNCONFIRMED -> "AniList may have received the change. Pull again before retrying."
                    AniListWatchlistFailure.ACCOUNT_CHANGED, AniListWatchlistFailure.REMOTE_CHANGED ->
                        "Your account or list changed. Pull again before publishing."
                    else -> "Could not read the AniList library. Check your connection and access token."
                }
            } catch (_: Exception) {
                message = "The operation could not be completed. Pull again to refresh the preview."
                ready = null
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("AniList library") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Pull loads a preview. Import adds missing titles without replacing your library. Publish changes only progress and status for the chosen linked season.")
                Text("Use an access token from an AniList application you are authorized to use. It stays in memory until this dialog closes.")
                OutlinedTextField(
                    value = credential, onValueChange = { credential = it; ready = null; pending = null },
                    label = { Text("AniList access token") }, visualTransformation = PasswordVisualTransformation(),
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                )
                Button(enabled = credential.isNotBlank() && !busy, onClick = {
                    runAction {
                        ready = null
                        val snapshot = client.readAnimeList(credential.trim())
                        val rows = inspectAniListRows(snapshot)
                        val local = model.localAniListAnime()
                        ready = LibraryPreview(snapshot, model.previewAniListAnime(rows.importRows), planPublications(local, snapshot), rows.ambiguousMediaIds)
                    }
                }) { Text("Pull anime list") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotEmpty()) Text(message)
                ready?.let { preview ->
                    Text("AniList account: ${preview.snapshot.account.name}", style = MaterialTheme.typography.titleSmall)
                    Text("${preview.snapshot.entries.size} list rows · ${preview.missing.size} new local entries")
                    if (preview.ambiguousMediaIds.isNotEmpty()) {
                        Text("Skipped duplicate AniList IDs: ${preview.ambiguousMediaIds.joinToString()}")
                    }
                    preview.missing.take(8).forEach { Text(it.title) }
                    if (preview.missing.size > 8) Text("…and ${preview.missing.size - 8} more")
                    if (preview.missing.isNotEmpty()) {
                        Button(enabled = !busy, onClick = {
                            runAction {
                                val count = model.importAniListAnime(preview.missing)
                                ready = preview.copy(missing = emptyList())
                                message = "Added $count entries. Existing entries were not changed."
                            }
                        }) { Text("Import ${preview.missing.size} new entries") }
                    }
                    HorizontalDivider()
                    Text("Publish local changes", style = MaterialTheme.typography.titleSmall)
                    if (preview.publications.isEmpty()) Text("No linked seasons with publishable changes.")
                    preview.publications.forEach { proposal ->
                        val field = if (proposal.remote == null) "Add" else if (proposal.progress != null) "Progress" else "Status"
                        val label = if (proposal.conflict) "Resolve $field conflict" else field
                        TextButton(enabled = !busy, onClick = { pending = proposal }) { Text("$label · ${proposal.part.label}") }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Close") } },
    )
    val proposal = pending
    val preview = ready
    if (proposal != null && preview != null) {
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Publish to ${preview.snapshot.account.name}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(proposal.part.label)
                    if (proposal.conflict) Text("The two values differ. Keep AniList unless you explicitly choose to publish the local value.")
                    proposal.progress?.let { Text("Progress: ${proposal.remote?.progress ?: "unset"} → $it") }
                    proposal.status?.let { Text("Status: ${proposal.remote?.status ?: "unset"} → $it") }
                    if (proposal.remote == null) Text("This will add a normal anime entry to the AniList list.")
                }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(if (proposal.conflict) "Keep AniList" else "Cancel") } },
            confirmButton = { Button(onClick = {
                pending = null
                runAction {
                    val key = checkNotNull(proposal.part.key)
                    val current = model.localAniListAnime().filter { it.key == key }.singleOrNull()
                    if (current != proposal.part) {
                        ready = null
                        message = "The local season changed. Pull again before publishing."
                    } else {
                        val verified = client.publish(credential.trim(), preview.snapshot.account.id, key.id, proposal.remote?.state,
                            progress = proposal.progress, status = proposal.status)
                        val snapshot = preview.snapshot.copy(entries = preview.snapshot.entries.filterNot { it.mediaId == key.id } + verified)
                        ready = preview.copy(snapshot = snapshot, publications = planPublications(model.localAniListAnime(), snapshot))
                        message = "Published and verified on AniList."
                    }
                }
            }) { Text(if (proposal.conflict) "Use local and publish" else "Publish") } },
        )
    }
}

private data class LibraryPreview(
    val snapshot: AniListWatchlistSnapshot,
    val missing: List<AniListImportRow>,
    val publications: List<Publication>,
    val ambiguousMediaIds: List<Int>,
)
