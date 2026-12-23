package com.hikari.app.ui.screens
import com.hikari.app.i18n.tr

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.hikari.app.data.MediaType
import com.hikari.app.download.DownloadKind
import com.hikari.app.download.DownloadStatus
import com.hikari.app.download.DownloadTask
import com.hikari.app.download.DownloadsRepository
import com.hikari.app.download.TorrentDownloadEngine
import com.hikari.app.player.PlayerActivity
import com.hikari.app.ui.PosterLoader
import com.hikari.app.ui.components.EmptyState
import com.hikari.app.ui.navigation.LocalTaskbarInset
import com.hikari.app.ui.navigation.Routes
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun DownloadsScreen(nav: NavHostController, embedded: Boolean = false) {
    val context = LocalContext.current
    val tasks by DownloadsRepository.tasks.collectAsState()
    LaunchedEffect(Unit) { DownloadsRepository.ensureLoaded(context) }

    var showAddMagnet by remember { mutableStateOf(false) }

    val active = tasks.filter { it.status != DownloadStatus.DONE }
    val done = tasks.filter { it.status == DownloadStatus.DONE }
    // Untitled-task fallback, read here in the @Composable body: tr() can't
    // run inside LazyColumn's content lambda or groupBy {} below.
    val blankTitle = tr("Video")

    LazyColumn(
        // Downloads position held across visits (see ScrollKeeper).
        state = com.hikari.app.ui.components.keptListState("downloads"),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 16.dp,
            // Clear of the floating taskbar (0 when there is no bar).
            bottom = LocalTaskbarInset.current + 16.dp,
        )
    ) {
        item(key = "downloads-header-bar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (!embedded) {
                    Text(
                        tr("Downloads"),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                } else {
                    Spacer(Modifier.width(1.dp))
                }
                FilledTonalButton(
                    onClick = { showAddMagnet = true },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(tr("Add magnet"))
                }
            }
        }
        if (tasks.isEmpty()) {
            item {
                EmptyState(
                    title = tr("No downloads yet"),
                    subtitle = tr(
                        "Tap the Download button while watching a video to save it for " +
                            "offline viewing inside Hikari, into your phone's Downloads folder, " +
                            "or tap Add magnet above to paste a torrent link directly."
                    ),
                    actionLabel = tr("Browse"),
                    action = { Routes.navigateTab(nav, Routes.HOME) }
                )
            }
        } else {
            if (active.isNotEmpty()) {
                item {
                    Text(
                        tr("In progress"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                val activeGroups = active.distinctBy { it.id }
                    .groupBy { it.title.ifBlank { blankTitle } }
                for ((folder, folderTasks) in activeGroups) {
                    item(key = "active-folder-$folder") {
                        Text(
                            folder,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                        )
                    }
                    items(folderTasks, key = { "active-" + it.id }) { t ->
                        DownloadRow(t, onDelete = { DownloadsRepository.remove(context, t.id) })
                    }
                }
            }
            if (done.isNotEmpty()) {
                item {
                    Text(
                        tr("Completed"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(
                            top = if (active.isEmpty()) 0.dp else 16.dp,
                            bottom = 4.dp
                        )
                    )
                }
                val doneGroups = done.distinctBy { it.id }
                    .groupBy { it.title.ifBlank { blankTitle } }
                for ((folder, folderTasks) in doneGroups) {
                    item(key = "done-folder-$folder") {
                        Text(
                            folder,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                        )
                    }
                    items(folderTasks, key = { "done-" + it.id }) { t ->
                        DownloadRow(t, onDelete = { DownloadsRepository.remove(context, t.id) })
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (showAddMagnet) {
        AddMagnetDialog(
            onDismiss = { showAddMagnet = false },
            onStart = { rawLink, customTitle, kind ->
                val normalized = TorrentDownloadEngine.normalizeInput(rawLink)
                if (normalized.isBlank()) return@AddMagnetDialog
                val title = customTitle.trim()
                    .ifBlank { TorrentDownloadEngine.displayNameFromLink(normalized) }
                    .ifBlank { "Torrent" }
                val task = DownloadTask(
                    id = DownloadTask.idFor("magnet", normalized, "", kind),
                    title = title,
                    providerId = "magnet",
                    mediaId = normalized,
                    sourceName = "Torrent",
                    url = normalized,
                    isM3u8 = false,
                    isTorrent = true,
                    kind = kind,
                    status = DownloadStatus.QUEUED,
                    createdAt = System.currentTimeMillis(),
                    resumePartial = false,
                )
                DownloadsRepository.enqueue(context, task)
                Toast.makeText(
                    context,
                    if (kind == DownloadKind.EXPORT) "Torrent download started (phone storage)…"
                    else "Torrent download started (offline)…",
                    Toast.LENGTH_SHORT,
                ).show()
                showAddMagnet = false
            },
        )
    }
}

@Composable
private fun AddMagnetDialog(
    onDismiss: () -> Unit,
    onStart: (link: String, title: String, kind: DownloadKind) -> Unit,
) {
    val context = LocalContext.current

    fun readClipboard(): String = runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
    }.getOrDefault("")

    val initialClip = remember {
        readClipboard().takeIf { TorrentDownloadEngine.looksLikeTorrent(it) }.orEmpty()
    }
    var link by remember { mutableStateOf(initialClip) }
    var title by remember { mutableStateOf(TorrentDownloadEngine.displayNameFromLink(initialClip)) }
    var kind by remember { mutableStateOf(DownloadKind.EXPORT) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Add magnet or torrent")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = link,
                    onValueChange = { next ->
                        link = next
                        errorMsg = null
                        if (title.isBlank()) {
                            val dn = TorrentDownloadEngine.displayNameFromLink(next)
                            if (dn.isNotBlank()) title = dn
                        }
                    },
                    label = { Text(tr("Magnet link, hash, or .torrent URL")) },
                    placeholder = { Text("magnet:?xt=urn:btih:…") },
                    singleLine = false,
                    maxLines = 3,
                    trailingIcon = {
                        IconButton(onClick = {
                            val clip = readClipboard()
                            if (clip.isNotBlank()) {
                                link = clip
                                errorMsg = null
                                val dn = TorrentDownloadEngine.displayNameFromLink(clip)
                                if (dn.isNotBlank()) title = dn
                            }
                        }) {
                            Icon(
                                Icons.Filled.ContentPaste,
                                contentDescription = tr("Paste"),
                            )
                        }
                    },
                    isError = errorMsg != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(tr("Title (optional)")) },
                    placeholder = { Text(tr("Auto-detected from torrent")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = kind == DownloadKind.OFFLINE,
                        onClick = { kind = DownloadKind.OFFLINE },
                        label = { Text(tr("In Hikari")) },
                    )
                    FilterChip(
                        selected = kind == DownloadKind.EXPORT,
                        onClick = { kind = DownloadKind.EXPORT },
                        label = { Text(tr("Phone storage")) },
                    )
                }
                if (errorMsg != null) {
                    Text(
                        errorMsg!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val normalized = TorrentDownloadEngine.normalizeInput(link)
                if (normalized.isBlank()) {
                    errorMsg = "Enter a valid magnet:? link, infohash, or .torrent URL."
                } else {
                    onStart(normalized, title, kind)
                }
            }) {
                Text(tr("Download"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("Cancel"))
            }
        },
    )
}

@Composable
private fun DownloadRow(t: DownloadTask, onDelete: () -> Unit) {
    val context = LocalContext.current
    // Television rows read white/muted on the black page (desktop language).
    val tvDl = com.hikari.app.tv.TvMode.current()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val poster = PosterLoader.model(t.poster)
        if (poster != null) {
            AsyncImage(
                model = poster,
                contentDescription = null,
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop
            )
        } else {
            Box(
                Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (tvDl) com.hikari.app.tv.TvDesktop.SurfaceElevated
                        else MaterialTheme.colorScheme.surfaceVariant
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Download,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                t.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (tvDl) com.hikari.app.tv.TvDesktop.TextPrimary else Color.Unspecified,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = buildString {
                if (t.episodeLabel.isNotBlank()) append(t.episodeLabel).append("  ·  ")
                append(t.sourceName.ifBlank { if (t.isTorrent) "Torrent" else "Server" })
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (tvDl) com.hikari.app.tv.TvDesktop.TextMuted
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                statusLine(t),
                style = MaterialTheme.typography.labelSmall,
                color = when (t.status) {
                    DownloadStatus.FAILED -> MaterialTheme.colorScheme.error
                    DownloadStatus.DONE -> MaterialTheme.colorScheme.primary
                    else -> if (tvDl) com.hikari.app.tv.TvDesktop.TextMuted
                    else MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (t.status == DownloadStatus.RUNNING ||
                t.status == DownloadStatus.CONVERTING ||
                t.status == DownloadStatus.QUEUED ||
                t.status == DownloadStatus.PAUSED
            ) {
                Spacer(Modifier.height(6.dp))
                if (t.status == DownloadStatus.CONVERTING) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else if (t.progress > 0f) {
                    LinearProgressIndicator(
                        progress = { t.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            when (t.status) {
                DownloadStatus.RUNNING, DownloadStatus.QUEUED -> {
                    IconButton(onClick = { DownloadsRepository.pause(context, t.id) }) {
                        Icon(Icons.Filled.Pause, contentDescription = tr("Pause"))
                    }
                }
                DownloadStatus.CONVERTING -> {
                    Box(
                        Modifier.size(40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }
                DownloadStatus.PAUSED -> {
                    IconButton(onClick = { DownloadsRepository.resume(context, t.id) }) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = tr("Resume"))
                    }
                }
                DownloadStatus.FAILED -> {
                    IconButton(onClick = { DownloadsRepository.resume(context, t.id) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = tr("Retry"))
                    }
                }
                DownloadStatus.DONE -> {
                    if (t.playableOffline) {
                        IconButton(onClick = { playOffline(context, t) }) {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = tr("Play offline"),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else if (t.playableSaved) {
                        IconButton(onClick = { playSaved(context, t) }) {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = tr("Play"),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        Icon(
                            Icons.Filled.DownloadDone,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                    }
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = tr("Delete"),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private fun statusLine(t: DownloadTask): String {
    val pct = (t.progress * 100).toInt()
    return when (t.status) {
        DownloadStatus.QUEUED -> "Queued"
        DownloadStatus.RUNNING -> buildString {
            val detail = t.statusDetail?.takeIf { it.isNotBlank() }
            if (detail != null) {
                append(detail)
            } else {
                append("Downloading")
                if (t.progress > 0f) append(" · $pct%")
            }
            if (t.bytesDone > 0 && t.bytesTotal > 0) {
                append(" · ").append(fmtBytes(t.bytesDone)).append(" / ").append(fmtBytes(t.bytesTotal))
            }
            if (t.bytesPerSec > 0L) append(" · ").append(fmtSpeed(t.bytesPerSec))
            if (t.isTorrent && t.peers > 0) {
                append(" · ").append(t.peers).append(" peers")
                if (t.seeds > 0) append(" (").append(t.seeds).append(" seeds)")
            }
            if (t.kind == DownloadKind.EXPORT) append("  →  phone storage")
        }
        DownloadStatus.CONVERTING -> buildString {
            append(if (t.isTorrent) "Saving" else "Converting")
            if (t.kind == DownloadKind.EXPORT) append("  →  phone storage")
        }
        DownloadStatus.PAUSED -> "Paused" + if (t.progress > 0f) " · $pct%" else ""
        DownloadStatus.FAILED -> "Failed" + (t.error?.let { " · $it" } ?: "")
        DownloadStatus.DONE -> when {
            t.kind == DownloadKind.EXPORT && t.playableOffline -> "Saved to Downloads · also available offline"
            t.kind == DownloadKind.EXPORT ->
                "Saved to phone storage (Downloads/Hikari) — tap ▶ to play"
            else -> "Available offline"
        }
    }
}

private fun fmtBytes(b: Long): String {
    if (b <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var v = b.toDouble()
    var i = 0
    while (v >= 1024 && i < units.size - 1) {
        v /= 1024
        i++
    }
    return if (i == 0) "${b} ${units[0]}"
    else String.format(java.util.Locale.US, "%.1f %s", v, units[i])
}

private fun fmtSpeed(bps: Long): String =
    if (bps <= 0L) "" else fmtBytes(bps) + "/s"

private fun playOffline(context: Context, t: DownloadTask) {
    val path = t.localPath ?: return
    val file = java.io.File(path)
    if (!file.exists()) return
    val src = JSONObject()
        .put("name", t.sourceName.ifBlank { "Download" })
        .put("url", Uri.fromFile(file).toString())
        .put("headers", JSONObject())
        .put("isM3u8", path.endsWith(".m3u8", ignoreCase = true))
        .put("isMpd", false)
        .put("isTorrent", false)
        .put("local", true)
        .put("subtitles", JSONArray())
    val payload = JSONArray().put(src).toString()
    val intent = Intent(context, PlayerActivity::class.java).apply {
        putExtra("title", t.title)
        putExtra("sources", payload)
        putExtra("showLoadingBanner", false)
        if (t.providerId.isNotBlank() && t.mediaId.isNotBlank()) {
            putExtra("histTitle", t.title)
            putExtra("histProviderId", t.providerId)
            putExtra("histMediaId", t.mediaId)
            putExtra("histType", MediaType.UNKNOWN.name)
            putExtra("histPoster", PosterLoader.tokenize(t.poster).orEmpty())
            putExtra("histEpisodeId", t.episodeId)
            putExtra("histEpisodeName", t.episodeLabel)
        }
    }
    runCatching { context.startActivity(intent) }
}

/** Plays an EXPORTED file (a MediaStore content:// URI, or a plain path on
 *  pre-Q) through Hikari's own player, which ships software audio decoders. */
private fun playSaved(context: Context, t: DownloadTask) {
    val saved = t.savedUri ?: return
    if (saved.isBlank()) return
    val uri = when {
        saved.startsWith("content:") || saved.startsWith("file:") -> Uri.parse(saved)
        else -> Uri.fromFile(java.io.File(saved))
    }
    val src = JSONObject()
        .put("name", t.sourceName.ifBlank { "Download" })
        .put("url", uri.toString())
        .put("headers", JSONObject())
        .put("isM3u8", false)
        .put("isMpd", false)
        .put("isTorrent", false)
        .put("local", true)
        .put("subtitles", JSONArray())
    val payload = JSONArray().put(src).toString()
    val intent = Intent(context, PlayerActivity::class.java).apply {
        putExtra("title", t.title)
        putExtra("sources", payload)
        putExtra("showLoadingBanner", false)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent) }
}
