package org.anibeaver.anibeaver.ui.modals

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.core.sync.*
import org.anibeaver.anibeaver.db.AniListPullSelection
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
                Text("Loading a preview does not change either library. Pull, import, and publish are separate actions.")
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
                        ready = LibraryPreview(snapshot, model.previewAniListAnime(rows.importRows),
                            model.previewLinkedAniListSeasons(snapshot), planPublications(local, snapshot), rows.ambiguousMediaIds)
                    }
                }) { Text("Load AniList preview") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotEmpty()) Text(message)
                ready?.let { preview ->
                    Text("AniList account: ${preview.snapshot.account.name}", style = MaterialTheme.typography.titleSmall)
                    HorizontalDivider()
                    AniListPullReview(preview.pull, busy) { selections ->
                        runAction {
                            val result = model.pullLinkedAniListSeasons(selections)
                            val applied = "Updated ${result.updatedFields} season fields locally. Nothing was sent to AniList."
                            if (result.staleFields > 0) {
                                ready = null
                                message = "$applied Skipped ${result.staleFields} fields because local seasons or links changed. Load a new preview."
                            } else {
                                ready = preview.copy(pull = model.previewLinkedAniListSeasons(preview.snapshot),
                                    publications = planPublications(model.localAniListAnime(), preview.snapshot), pullMessage = applied)
                            }
                        }
                    }
                    if (preview.pullMessage.isNotEmpty()) Text(preview.pullMessage)
                    HorizontalDivider()
                    Text("Import new anime", style = MaterialTheme.typography.titleSmall)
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
                    Text("Publish local changes to AniList", style = MaterialTheme.typography.titleSmall)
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
                        ready = preview.copy(snapshot = snapshot, publications = planPublications(model.localAniListAnime(), snapshot),
                            pull = model.previewLinkedAniListSeasons(snapshot), pullMessage = "")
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
    val pull: AniListPullPlan,
    val publications: List<Publication>,
    val ambiguousMediaIds: List<Int>,
    val pullMessage: String = "",
)

@Composable
internal fun AniListPullReview(plan: AniListPullPlan, busy: Boolean, onApply: (List<AniListPullSelection>) -> Unit) {
    Text("Pull into linked seasons", style = MaterialTheme.typography.titleSmall)
    if (plan.duplicateLocalIds.isNotEmpty()) {
        Text("Skipped duplicate local links: ${plan.duplicateLocalIds.sorted().joinToString()}")
    }
    if (plan.duplicateRemoteIds.isNotEmpty()) {
        Text("Skipped duplicate AniList rows: ${plan.duplicateRemoteIds.sorted().joinToString()}")
    }
    Text("Unset AniList values and unsupported statuses such as Repeating are not applied.")
    if (plan.changes.isEmpty()) {
        Text("No linked season changes to apply.")
        return
    }
    Text("Local values stay unchanged unless you select a field and apply. Only season progress and status can change.")
    val choices = remember(plan) { mutableStateMapOf<Long, AniListPullSelection>() }
    for (proposal in plan.changes) {
        val season = proposal.season
        val selection = choices[season.id] ?: AniListPullSelection(proposal)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${season.label} (AniList #${season.mediaId})", style = MaterialTheme.typography.labelLarge)
            proposal.progress?.let { field ->
                PullFieldChoice(season.label, "Progress", field, selection.takeProgress, !busy) {
                    choices[season.id] = (choices[season.id] ?: AniListPullSelection(proposal)).copy(takeProgress = it)
                }
            }
            proposal.status?.let { field ->
                PullFieldChoice(season.label, "Status", field, selection.takeStatus, !busy) {
                    choices[season.id] = (choices[season.id] ?: AniListPullSelection(proposal)).copy(takeStatus = it)
                }
            }
        }
    }
    Button(enabled = !busy && choices.values.any { it.takeProgress || it.takeStatus }, onClick = {
        val selections = plan.changes.mapNotNull { choices[it.season.id] }.filter { it.takeProgress || it.takeStatus }
        choices.clear()
        onApply(selections)
    }) { Text("Apply selected locally") }
}

@Composable
private fun PullFieldChoice(season: String, name: String, field: AniListPullField<*>, checked: Boolean, enabled: Boolean,
                            onCheckedChange: (Boolean) -> Unit) {
    val comparison = "$name${if (field.conflict) " conflict" else ""}: Local ${field.local ?: "unset"} · AniList ${field.aniList}"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .semantics { contentDescription = "$season — $comparison" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(comparison)
    }
}
