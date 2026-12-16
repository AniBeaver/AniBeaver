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
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.sync.*
import org.anibeaver.anibeaver.db.AniListPullSelection
import org.anibeaver.anibeaver.ui.AnimeViewModel

@Composable
internal fun AniListLibraryDialog(
    model: AnimeViewModel,
    liveEnabled: Boolean = System.getenv("ANIBEAVER_ENABLE_ANILIST_SYNC") == "1",
    client: AniListWatchlistClient? = null,
    onDismiss: () -> Unit,
) {
    var page by remember { mutableStateOf(SyncPage.Overview) }
    val back = { page = SyncPage.Overview }
    when {
        page == SyncPage.Sample -> WatchlistPreviewDialog(onBack = back, onDismiss = onDismiss)
        page == SyncPage.Account && liveEnabled -> AniListAccountDialog(
            model, client ?: rememberAniListWatchlistClient(), onBack = back, onDismiss = onDismiss,
        )
        else -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("AniList sync") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Try an offline example without connecting an account or changing either library.")
                    Button(onClick = { page = SyncPage.Sample }) { Text("Preview sample data") }
                    HorizontalDivider()
                    Text("Sync an anime library", style = MaterialTheme.typography.titleSmall)
                    Text("Pull selected progress and status into AniBeaver, import missing anime, or confirm a publish to AniList. There is no background sync.")
                    if (liveEnabled) {
                        Text("Live sync is opted in for this launch. Use an access token from an authorized AniList client.")
                        OutlinedButton(onClick = { page = SyncPage.Account }) { Text("Use authorized account") }
                    } else {
                        Text("Live sync is off by default. Account access requires an authorized AniList client and a launch with ANIBEAVER_ENABLE_ANILIST_SYNC=1.")
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
    }
}

private enum class SyncPage { Overview, Sample, Account }

@Composable
private fun rememberAniListWatchlistClient(): AniListWatchlistClient {
    val http = remember {
        HttpClient(CIO) {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = 25_000 }
        }
    }
    DisposableEffect(http) { onDispose { http.close() } }
    return remember(http) { AniListWatchlistClient(http) }
}

@Composable
private fun AniListAccountDialog(
    model: AnimeViewModel,
    client: AniListWatchlistClient,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var credential by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf<LibraryPreview?>(null) }
    var pending by remember { mutableStateOf<PendingPublication?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    suspend fun inspect(snapshot: AniListWatchlistSnapshot): LibraryPreview = model.withLibraryWrite {
        val rows = inspectAniListRows(snapshot)
        LibraryPreview(snapshot, model.previewAniListAnime(rows.importRows), model.previewLinkedAniListSeasons(snapshot),
            planPublications(model.localAniListAnime(), snapshot))
    }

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
                    AniListWatchlistFailure.UNCONFIRMED -> "AniList may have received the change. Load a new preview before retrying."
                    AniListWatchlistFailure.ACCOUNT_CHANGED, AniListWatchlistFailure.REMOTE_CHANGED ->
                        "Your account or list changed. Load a new preview before publishing."
                    else -> "Could not read the AniList library. Check your connection and access token."
                }
            } catch (_: Exception) {
                message = "The operation could not be completed. Load a new preview."
                ready = null
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("AniList account sync") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Loading a preview does not change either library. Apply selected fields locally or explicitly publish them to AniList.")
                Text("Use an access token from an authorized AniList client. The token is cleared when you leave this screen.")
                OutlinedTextField(
                    value = credential, onValueChange = { credential = it; ready = null; pending = null },
                    label = { Text("AniList access token") }, visualTransformation = PasswordVisualTransformation(),
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                )
                Button(enabled = credential.isNotBlank() && !busy, onClick = {
                    runAction {
                        ready = null
                        ready = inspect(client.readAnimeList(credential.trim()))
                    }
                }) { Text("Load AniList preview") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                ready?.let { Text("AniList account: ${it.snapshot.account.name}", style = MaterialTheme.typography.titleSmall) }
                ready?.let { preview ->
                    HorizontalDivider()
                    AniListSeasonReview(preview.pull, preview.publications, busy,
                        onPublish = { label, proposal -> pending = PendingPublication(label, proposal) },
                    ) { selections ->
                        runAction {
                            val result = model.pullLinkedAniListSeasons(selections)
                            val applied = "Updated ${result.updatedFields} season fields locally. Nothing was sent to AniList."
                            if (result.staleFields > 0) {
                                ready = null
                                message = "$applied Skipped ${result.staleFields} fields because local seasons or links changed. Load a new preview."
                            } else {
                                ready = inspect(preview.snapshot)
                                message = applied
                            }
                        }
                    }
                    HorizontalDivider()
                    Text("Import new anime", style = MaterialTheme.typography.titleSmall)
                    Text("${preview.snapshot.entries.size} list rows · ${preview.missing.size} new local entries")
                    preview.missing.take(8).forEach { Text(it.title) }
                    if (preview.missing.size > 8) Text("…and ${preview.missing.size - 8} more")
                    if (preview.missing.isNotEmpty()) {
                        Button(enabled = !busy, onClick = {
                            runAction {
                                val count = model.importAniListAnime(preview.missing)
                                ready = inspect(preview.snapshot)
                                message = "Added $count entries. Existing entries were not changed."
                            }
                        }) { Text("Import ${preview.missing.size} new entries") }
                    }
                }
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                if (message.isNotEmpty()) Text(message, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(enabled = !busy, onClick = onBack) { Text("Back") }
                    TextButton(enabled = !busy, onClick = onDismiss) { Text("Close") }
                }
            }
        },
    )
    val publication = pending
    val preview = ready
    if (publication != null && preview != null) {
        val proposal = publication.proposal
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Publish to ${preview.snapshot.account.name}?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(publication.label)
                    if (proposal.conflict) Text("Publishing replaces this field on AniList. Cancel to leave both libraries unchanged.")
                    proposal.progress?.let { Text("Progress: ${proposal.remote?.progress ?: "unset"} → $it") }
                    proposal.status?.let { Text("Status: ${aniListStatusLabel(proposal.remote?.status) ?: "unset"} → ${aniListStatusLabel(it)}") }
                    if (proposal.remote == null) Text("This will add a normal anime entry to the AniList list.")
                }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
            confirmButton = { Button(onClick = {
                pending = null
                runAction {
                    val key = checkNotNull(proposal.part.key)
                    val current = model.localAniListAnime().filter { it.key == key }.singleOrNull()
                    if (current != proposal.part) {
                        ready = null
                        message = "The local season changed. Load a new preview before publishing."
                    } else {
                        val verified = client.publish(credential.trim(), preview.snapshot.account.id, key.id, proposal.remote?.state,
                            progress = proposal.progress, status = proposal.status)
                        val snapshot = preview.snapshot.copy(entries = preview.snapshot.entries.filterNot { it.mediaId == key.id } + verified)
                        ready = inspect(snapshot)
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
)

private data class PendingPublication(val label: String, val proposal: Publication)

@Composable
internal fun AniListSeasonReview(
    plan: AniListPullPlan,
    publications: List<Publication>,
    busy: Boolean,
    onPublish: (String, Publication) -> Unit,
    onApply: (List<AniListPullSelection>) -> Unit,
) {
    Text("Linked season review", style = MaterialTheme.typography.titleSmall)
    if (plan.duplicateLocalIds.isNotEmpty()) {
        Text("Skipped duplicate local links: ${plan.duplicateLocalIds.sorted().joinToString()}")
    }
    if (plan.duplicateRemoteIds.isNotEmpty()) {
        Text("Skipped duplicate AniList rows: ${plan.duplicateRemoteIds.sorted().joinToString()}")
    }
    val seasons = remember(plan, publications) { seasonReviews(plan, publications) }
    if (seasons.isEmpty()) {
        Text("No reviewable linked-season changes.")
        return
    }
    val fields = seasons.flatMap { it.fields }
    val additions = seasons.count { it.add != null }
    val conflicts = fields.count { it.conflict }
    Text("${fields.count { it.pull && !it.conflict }} incoming · ${fields.count { it.publish != null && !it.conflict }} outgoing · $conflicts ${if (conflicts == 1) "conflict" else "conflicts"}" +
        if (additions > 0) " · $additions to add on AniList" else "")
    Text("Unselected fields stay unchanged. Select values to apply locally, or confirm a publish to update AniList. Unset values and unsupported AniList statuses are not copied locally.")
    val choices = remember(plan, publications) { mutableStateMapOf<Long, AniListPullSelection>() }
    for (season in seasons) {
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${season.label} (AniList #${season.mediaId})", style = MaterialTheme.typography.labelLarge)
                for (field in season.fields) {
                    val comparison = field.comparison
                    val pull = season.pull
                    if (field.pull && pull != null) {
                        val selection = choices[pull.season.id] ?: AniListPullSelection(pull)
                        PullFieldChoice(season.label, comparison, if (field.progress) selection.takeProgress else selection.takeStatus, !busy) { checked ->
                            val current = choices[pull.season.id] ?: AniListPullSelection(pull)
                            choices[pull.season.id] = if (field.progress) current.copy(takeProgress = checked) else current.copy(takeStatus = checked)
                        }
                    } else {
                        Text(comparison)
                    }
                    field.publish?.let { proposal ->
                        PublishReviewButton(season.label, if (field.progress) "Publish local progress" else "Publish local status", !busy) {
                            onPublish(season.label, proposal)
                        }
                    }
                }
                season.add?.let { proposal ->
                    Text("Not on your AniList yet.")
                    proposal.progress?.let { Text("Progress: Local $it") }
                    Text("Status: Local ${aniListStatusLabel(proposal.status)}")
                    PublishReviewButton(season.label, "Add to AniList", !busy) { onPublish(season.label, proposal) }
                }
            }
        }
    }
    if (plan.changes.isNotEmpty()) {
        Button(enabled = !busy && choices.values.any { it.takeProgress || it.takeStatus }, onClick = {
            val selections = plan.changes.mapNotNull { choices[it.season.id] }.filter { it.takeProgress || it.takeStatus }
            choices.clear()
            onApply(selections)
        }) { Text("Apply selected locally") }
    }
}

private data class SeasonReview(
    val mediaId: Int,
    val label: String,
    val pull: AniListSeasonPull?,
    val fields: List<ReviewField>,
    val add: Publication?,
)

private data class ReviewField(
    val progress: Boolean,
    val local: String?,
    val remote: String?,
    val pull: Boolean,
    val publish: Publication?,
    val conflict: Boolean,
) {
    val comparison: String get() {
        val direction = if (conflict) "conflict" else if (pull) "incoming" else "outgoing"
        return "${if (progress) "Progress" else "Status"} $direction: Local ${local ?: "unset"} · AniList ${remote ?: "unset"}"
    }
}

private fun seasonReviews(plan: AniListPullPlan, publications: List<Publication>): List<SeasonReview> {
    val pulls = plan.changes.associateBy { checkNotNull(it.season.mediaId) }
    val outgoing = publications.groupBy { checkNotNull(it.part.key).id }
    return (pulls.keys + outgoing.keys).map { mediaId ->
        val pull = pulls[mediaId]
        val proposals = outgoing[mediaId].orEmpty()
        val progress = proposals.firstOrNull { it.remote != null && it.progress != null }
        val status = proposals.firstOrNull { it.remote != null && it.status != null }
        val fields = buildList {
            val incomingProgress = pull?.progress
            if (incomingProgress != null || progress != null) {
                add(ReviewField(true, (incomingProgress?.local ?: progress?.progress)?.toString(),
                    (incomingProgress?.aniList ?: progress?.remote?.progress)?.toString(),
                    incomingProgress != null, progress, incomingProgress?.conflict == true || progress?.conflict == true))
            }
            val incomingStatus = pull?.status
            if (incomingStatus != null || status != null) {
                add(ReviewField(false, incomingStatus?.local?.toString() ?: aniListStatusLabel(status?.status),
                    incomingStatus?.aniList?.toString() ?: aniListStatusLabel(status?.remote?.status),
                    incomingStatus != null, status, incomingStatus?.conflict == true || status?.conflict == true))
            }
        }
        val label = pull?.season?.label ?: proposals.first().part.label.trimEnd().removeSuffix("·").trimEnd()
        SeasonReview(mediaId, label, pull, fields, proposals.firstOrNull { it.remote == null })
    }
}

private fun aniListStatusLabel(status: String?): String? = when (status) {
    "CURRENT" -> Status.Watching.toString()
    "COMPLETED" -> Status.Completed.toString()
    "PAUSED" -> Status.Paused.toString()
    "DROPPED" -> Status.Dropped.toString()
    "PLANNING" -> Status.Planning.toString()
    else -> status
}

@Composable
private fun PublishReviewButton(season: String, action: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick, Modifier.semantics { contentDescription = "$season — $action" }, enabled = enabled) { Text(action) }
}

@Composable
private fun PullFieldChoice(season: String, comparison: String, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .semantics { contentDescription = "$season — $comparison" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Column {
            Text(comparison)
            Text("Take AniList locally", style = MaterialTheme.typography.bodySmall)
        }
    }
}
