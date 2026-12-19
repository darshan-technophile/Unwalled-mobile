package app.unwalled.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.unwalled.data.LibraryStore
import app.unwalled.net.PlaylistImport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface ImportPhase {
    data object Idle : ImportPhase
    data class Fetching(val label: String) : ImportPhase
    data class Matching(val done: Int, val total: Int, val current: String) : ImportPhase
    data class Done(
        val playlistName: String,
        val matched: Int,
        val total: Int,
        val unmatched: List<String>,
        val notes: List<String>,
    ) : ImportPhase
    data class Failed(val message: String) : ImportPhase
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportPlaylistSheet(
    library: LibraryStore,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var customName by remember { mutableStateOf("") }
    var phase by remember { mutableStateOf<ImportPhase>(ImportPhase.Idle) }
    var job by remember { mutableStateOf<Job?>(null) }
    var cancelRequested by remember { mutableStateOf(false) }

    fun runImport(fetchLabel: String, fetch: () -> PlaylistImport.Imported) {
        cancelRequested = false
        phase = ImportPhase.Fetching(fetchLabel)
        job = scope.launch {
            try {
                val imported = withContext(Dispatchers.IO) { fetch() }
                val name = customName.trim().ifBlank { imported.name }
                val notes = mutableListOf<String>()
                if (imported.truncated) {
                    notes += "that playlist is huge — imported the first " +
                        "${PlaylistImport.MAX_ENTRIES} tracks. the rest are still " +
                        "living their best life over there."
                }
                if (imported.directTracks != null) {
                    val tracks = imported.directTracks
                    library.createPlaylistWithTracks(name, tracks)
                    phase = ImportPhase.Done(
                        playlistName = name,
                        matched = tracks.distinctBy { it.videoId }.size,
                        total = imported.entries.size,
                        unmatched = emptyList(),
                        notes = notes,
                    )
                    return@launch
                }
                phase = ImportPhase.Matching(0, imported.entries.size, "")
                val result = withContext(Dispatchers.IO) {
                    PlaylistImport.match(
                        entries = imported.entries,
                        isCancelled = { cancelRequested },
                        onProgress = { done, total, current ->
                            scope.launch {
                                if (phase is ImportPhase.Matching) {
                                    phase = ImportPhase.Matching(done, total, current.label)
                                }
                            }
                        },
                    )
                }
                if (result.cancelled) {
                    notes += "you hit cancel, so we stopped there. " +
                        "kept what we'd already matched."
                }
                if (result.searchFailures > 0) {
                    notes += "search face-planted ${result.searchFailures} time(s) — " +
                        "network gremlins, probably. those tracks are in the ghost list below."
                }
                if (result.matched.isNotEmpty()) {
                    library.createPlaylistWithTracks(name, result.matched)
                }
                phase = ImportPhase.Done(
                    playlistName = name,
                    matched = result.matched.size,
                    total = imported.entries.size,
                    unmatched = result.unmatched.map { it.label },
                    notes = notes,
                )
            } catch (e: CancellationException) {
                phase = ImportPhase.Idle
            } catch (e: Exception) {
                phase = ImportPhase.Failed(
                    e.message ?: "import fell over. (${e.javaClass.simpleName})"
                )
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runImport("reading your file…") {
            var fileName = "imported playlist"
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    cursor.getString(idx)?.let { fileName = it }
                }
            }
            val content = context.contentResolver.openInputStream(uri)
                ?.bufferedReader()?.use { it.readText() }
                ?: throw PlaylistImport.ImportException(
                    "couldn't open that file. it ghosted the file picker."
                )
            PlaylistImport.parseFile(content, fileName)
        }
    }

    ModalBottomSheet(onDismissRequest = {
        if (phase !is ImportPhase.Matching && phase !is ImportPhase.Fetching) onDismiss()
    }) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .padding(bottom = 32.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text("import playlist", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                "bring your playlists home. spotify, apple music and youtube " +
                    "links work, or upload a json / csv export. tracks get " +
                    "matched on youtube — no account needed anywhere.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))

            when (val p = phase) {
                ImportPhase.Idle, is ImportPhase.Failed -> {
                    OutlinedTextField(
                        value = link,
                        onValueChange = { link = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("paste a public playlist link") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("playlist name (optional)") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            val parsed = PlaylistImport.parseLink(link)
                            if (parsed == null) {
                                phase = ImportPhase.Failed(
                                    "that link and i are not on speaking terms. " +
                                        "try a public spotify, apple music or " +
                                        "youtube playlist link."
                                )
                            } else {
                                runImport("fetching the playlist…") {
                                    PlaylistImport.fetchLink(parsed)
                                }
                            }
                        },
                        enabled = link.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("import from link") }
                    Spacer(Modifier.height(12.dp))
                    RowDivider("or")
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            filePicker.launch(
                                arrayOf(
                                    "application/json",
                                    "text/csv",
                                    "text/plain",
                                    "audio/x-mpegurl",
                                    "*/*",
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("pick a json / csv file") }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "exportify csv, spotify data-export json, plain " +
                            "title+artist json/csv, m3u, or 'artist - title' " +
                            "lines. max ${PlaylistImport.MAX_ENTRIES} tracks per import.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (p is ImportPhase.Failed) {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            p.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                is ImportPhase.Fetching -> {
                    Text(p.label, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                is ImportPhase.Matching -> {
                    Text(
                        "matching ${p.done}/${p.total} on youtube…",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (p.current.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            p.current,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = {
                            if (p.total == 0) 0f else p.done.toFloat() / p.total
                        },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = { cancelRequested = true }) {
                        Text("cancel (keeps what's matched)")
                    }
                }

                is ImportPhase.Done -> {
                    Text(
                        if (p.matched > 0) {
                            "done — ${p.matched} of ${p.total} tracks landed " +
                                "in \"${p.playlistName}\"."
                        } else {
                            "well. 0 of ${p.total} tracks matched. " +
                                "youtube is being difficult today."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    p.notes.forEach { note ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (p.unmatched.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "these tracks ghosted us:",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(Modifier.height(6.dp))
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            p.unmatched.forEach { label ->
                                Text(
                                    "· $label",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                        Text("nice")
                    }
                }
            }
        }
    }
}

@Composable
private fun RowDivider(label: String) {
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        HorizontalDivider(
            Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outline,
        )
        Text(
            "  $label  ",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(
            Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outline,
        )
    }
}
