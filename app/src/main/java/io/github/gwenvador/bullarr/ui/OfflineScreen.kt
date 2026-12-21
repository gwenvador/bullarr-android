package io.github.gwenvador.bullarr.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import io.github.gwenvador.bullarr.data.loadSeriesKomgaProgress
import kotlinx.coroutines.launch
import org.json.JSONObject
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.FiberNew
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import io.github.gwenvador.bullarr.ui.Icon
import io.github.gwenvador.bullarr.ui.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.gwenvador.bullarr.data.OfflineStore
import io.github.gwenvador.bullarr.data.ReadStatus
import io.github.gwenvador.bullarr.data.formatBytes
import io.github.gwenvador.bullarr.data.normalize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Albums copiés sur l'appareil : lisibles sans réseau. Synchronise l'avancement avec la bibliothèque dès que le serveur est joignable. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OfflineScreen(vm: AppViewModel) {
    val mgr = vm.offline
    val scope = rememberCoroutineScope()
    val all = remember(mgr.version, mgr.active.size) { mgr.store.list() }
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    // Recherche locale, sans accents : série, titre de l'album, numéro.
    val terms = normalize(query).split(' ').filter { it.isNotBlank() }
    val items = remember(all, query) {
        if (terms.isEmpty()) all else all.filter { it.searchKey().let { k -> terms.all { t -> t in k } } }
    }
    // Une section repliable par série ; pendant une recherche, tout est déplié.
    var sort by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("alpha") }
    val groups = remember(items, sort) {
        val grouped = items.groupBy { it.meta.seriesId?.toString() ?: it.meta.seriesTitle ?: "?" }.map { (k, v) ->
            val inside = when (sort) {
                "date" -> v.sortedByDescending { it.savedAt }
                "size" -> v.sortedByDescending { it.sizeBytes }
                else -> v.sortedWith(compareBy({ numberOf(it.meta.label) }, { it.meta.label ?: "" }))
            }
            OfflineGroup(k, v.first().meta.seriesTitle ?: "Autres", inside)
        }
        when (sort) {
            "date" -> grouped.sortedByDescending { g -> g.items.maxOf { it.savedAt } }
            "size" -> grouped.sortedByDescending { g -> g.items.sumOf { it.sizeBytes } }
            else -> grouped.sortedBy { normalize(it.title) }
        }
    }
    val closed = remember { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    var readTick by remember { mutableStateOf(0) }
    var activeOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    var groupToDelete by remember { mutableStateOf<OfflineGroup?>(null) }
    var toDelete by remember { mutableStateOf<OfflineStore.Item?>(null) }
    var menuFor by remember { mutableStateOf<OfflineStore.Item?>(null) }

    // Synchronisation silencieuse de l'avancement avec la bibliothèque / Komga quand le serveur est joignable.
    // Relancée au retour du réseau (onlineApi redevient non nul) : pousse ce qui a été lu hors ligne.
    LaunchedEffect(vm.onlineApi, all, vm.progressVersion) {
        val api = vm.onlineApi ?: return@LaunchedEffect
        if (all.isEmpty()) return@LaunchedEffect
        var changed = false
        // 1. Pousse les modifications faites hors ligne vers le serveur.
        val dirty = vm.reads.dirtyIds()
        for (volId in dirty) {
            val st = vm.reads.status(volId)
            val pushed = runCatching {
                when (st) {
                    ReadStatus.Read -> api.postObject("api/volumes/$volId/read-status", JSONObject().put("read", true))
                    ReadStatus.Unread -> api.postObject("api/volumes/$volId/read-status", JSONObject().put("read", false))
                    is ReadStatus.InProgress -> api.postObject(
                        "api/volumes/$volId/reader/progress",
                        JSONObject().put("page", st.page + 1).put("completed", false),
                    )
                }
            }.isSuccess
            if (pushed) { vm.reads.clearDirty(volId); changed = true }
        }
        // 2. Récupère l'état de lecture de la bibliothèque pour chaque série hors ligne.
        val remainingDirty = vm.reads.dirtyIds()
        val bySeries = all.filter { it.meta.seriesId != null }.groupBy { it.meta.seriesId!! }
        for ((sid, seriesItems) in bySeries) {
            val map = runCatching { loadSeriesKomgaProgress(api, sid) }.getOrNull() ?: continue
            for (item in seriesItems) {
                val vid = item.meta.volumeId
                if (vid in remainingDirty) continue
                val kp = map[vid]
                vm.reads.applyServerStatus(vid, item.meta.pageCount, kp?.completed == true, kp?.page ?: 0)
                changed = true
            }
        }
        if (changed) readTick++
    }

    fun toggleRead(item: OfflineStore.Item) {
        val vid = item.meta.volumeId
        val nextRead = vm.reads.status(vid) != ReadStatus.Read
        if (nextRead) vm.reads.markRead(vid) else vm.reads.markUnread(vid)
        readTick++
        val api = vm.onlineApi
        if (api == null) {
            vm.reads.markDirty(vid)
        } else {
            scope.launch {
                val ok = runCatching {
                    api.postObject("api/volumes/$vid/read-status", JSONObject().put("read", nextRead))
                }.isSuccess
                if (ok) { vm.reads.clearDirty(vid); vm.progressVersion++ }
                else vm.reads.markDirty(vid)
            }
        }
    }

    val controlsHeader: @Composable () -> Unit = {
        Column {
            if (all.isNotEmpty()) {
                CompactSearchField(
                    value = query, onValueChange = { query = it },
                    placeholder = "Rechercher dans les albums hors ligne…",
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                )
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "Trier", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    listOf(Triple("alpha", "Alphabétique", Icons.Outlined.SortByAlpha), Triple("date", "Date", Icons.Outlined.Schedule), Triple("size", "Taille", Icons.Outlined.Storage)).forEach { (k, l, ic) ->
                        FilterChip(selected = sort == k, onClick = { sort = k }, label = { Icon(ic, contentDescription = l, modifier = Modifier.size(18.dp)) })
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { vm.chooseOfflineGrid(!vm.offlineGrid) }, modifier = Modifier.size(38.dp)) {
                        Icon(
                            if (vm.offlineGrid) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,
                            contentDescription = if (vm.offlineGrid) "Afficher en liste" else "Afficher en miniatures",
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val total = items.sumOf { it.sizeBytes }
                Text(
                    when {
                        all.isEmpty() -> "Aucun album sur l'appareil."
                        items.isEmpty() -> "Aucun résultat pour « $query »."
                        terms.isNotEmpty() -> "${items.size} sur ${all.size} album(s) · ${formatBytes(total) ?: "0 o"}"
                        else -> "${items.size} album(s) · ${formatBytes(total) ?: "0 o"} sur l'appareil"
                    },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (vm.offlineGrid && all.isNotEmpty()) {
                    SizeSlider(vm.offlineCellSize, { vm.chooseOfflineCellSize(it) }, 80f..200f)
                }
            }
            // Hors ligne : les téléchargements ne peuvent pas avancer, on ne les montre pas.
            if (mgr.active.isNotEmpty() && !vm.offlineMode) {
                Row(
                    Modifier.fillMaxWidth().clickable { activeOpen = !activeOpen }.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (activeOpen) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight, contentDescription = if (activeOpen) "Replier" else "Déplier")
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.Outlined.Download, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("En cours (${mgr.active.size})", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.weight(1f))
                    val failedIds = mgr.active.filter { it.value.error != null }.keys.toList()
                    if (failedIds.isNotEmpty()) IconButton(onClick = { failedIds.forEach { mgr.start(it, mgr.titles[it] ?: "Album $it") } }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Tout reprendre (${failedIds.size} en erreur)", tint = MaterialTheme.colorScheme.error)
                    }
                    val runningIds = mgr.active.filter { it.value.error == null && !it.value.paused }.keys.toList()
                    val pausedIds = mgr.active.filter { it.value.paused }.keys.toList()
                    if (runningIds.isNotEmpty()) IconButton(onClick = { runningIds.forEach { mgr.pause(it) } }) {
                        Icon(Icons.Outlined.Pause, contentDescription = "Tout mettre en pause")
                    }
                    if (pausedIds.isNotEmpty()) IconButton(onClick = { pausedIds.forEach { mgr.resume(it) } }) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = "Tout reprendre les pauses (${pausedIds.size})", tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = { mgr.active.keys.toList().forEach { mgr.cancel(it) } }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Tout arrêter")
                    }
                }
                if (activeOpen) mgr.active.keys.sorted().forEach { id ->
                    val p = mgr.active[id] ?: return@forEach
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(mgr.titles[id] ?: "Album $id", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (p.error != null) IconButton(onClick = { mgr.start(id, mgr.titles[id] ?: "Album $id") }) { Icon(Icons.Outlined.Refresh, contentDescription = "Reprendre") }
                            else if (p.paused) IconButton(onClick = { mgr.resume(id) }) { Icon(Icons.Outlined.PlayArrow, contentDescription = "Reprendre", tint = MaterialTheme.colorScheme.primary) }
                            else IconButton(onClick = { mgr.pause(id) }) { Icon(Icons.Outlined.Pause, contentDescription = "Mettre en pause") }
                            IconButton(onClick = { mgr.cancel(id) }) { Icon(Icons.Outlined.Close, contentDescription = "Arrêter") }
                        }
                        if (p.error != null) ErrorCard(p.error)
                        else {
                            LinearProgressIndicator(
                                progress = { if (p.total > 0) p.done.toFloat() / p.total else 0f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text((if (p.paused) "En pause · " else "") + (if (p.total > 0) "${p.done} / ${p.total} pages" else "Préparation…"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }

    @Composable
    fun GroupHeader(g: OfflineGroup, open: Boolean) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable { closed[g.key] = open }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (open) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight, contentDescription = if (open) "Replier" else "Déplier")
                Spacer(Modifier.width(8.dp))
                Text(g.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val unread = remember(vm.progressVersion, readTick, g.items) { g.items.count { vm.reads.status(it.meta.volumeId) == ReadStatus.Unread } }
                Text(
                    listOfNotNull(if (unread > 0) "$unread non lu(s)" else null, "${g.items.size} album(s)", formatBytes(g.items.sumOf { it.sizeBytes })).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = { groupToDelete = g }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Supprimer tous les albums de ${g.title}", modifier = Modifier.size(20.dp))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }

    if (vm.offlineGrid) {
        LazyVerticalGrid(
            GridCells.Adaptive(vm.offlineCellSize.dp),
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 0.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) { controlsHeader() }
            groups.forEach { g ->
                // En mode miniatures, les séries sont dépliées par défaut pour montrer les couvertures.
                val open = terms.isNotEmpty() || closed[g.key] != true
                item(key = "g-${g.key}", span = { GridItemSpan(maxLineSpan) }) { GroupHeader(g, open) }
                if (open) gridItems(g.items, key = { it.meta.volumeId }) { item ->
                    val title = listOfNotNull(item.meta.seriesTitle, item.meta.label?.takeIf { l -> l.isNotBlank() }).joinToString(" · ").ifBlank { item.meta.title ?: "Album ${item.meta.volumeId}" }
                    val st = remember(vm.progressVersion, readTick) { vm.reads.status(item.meta.volumeId) }
                    OfflineCell(
                        item = item,
                        coverFile = mgr.store.pageFile(item.meta.volumeId, 1),
                        status = st,
                        onClick = { vm.reading = ReaderTarget(item.meta.volumeId, title) },
                        onLongClick = { menuFor = item },
                    )
                }
            }
            if (all.isEmpty() && mgr.active.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState("Rien hors ligne", "Dans la fiche d'un tome, touchez « Télécharger hors ligne » pour le lire sans réseau.")
                }
            }
        }
    } else {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item(key = "header") { controlsHeader() }
            groups.forEach { g ->
                val open = terms.isNotEmpty() || !(closed[g.key] ?: (groups.size > 4))
                item(key = "g-${g.key}") { GroupHeader(g, open) }
                if (open) items(g.items, key = { it.meta.volumeId }) { it ->
                    val title = listOfNotNull(it.meta.seriesTitle, it.meta.label?.takeIf { l -> l.isNotBlank() }).joinToString(" · ").ifBlank { it.meta.title ?: "Album ${it.meta.volumeId}" }
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.reading = ReaderTarget(it.meta.volumeId, title) }.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Thumb(mgr.store.pageFile(it.meta.volumeId, 1))
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            val rowTitle = it.meta.label?.takeIf { l -> l.isNotBlank() } ?: it.meta.title ?: title
                            Text(rowTitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            it.meta.title?.takeIf { t -> t != it.meta.seriesTitle && t != rowTitle }?.let { t ->
                                Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val st = remember(vm.progressVersion, readTick) { vm.reads.status(it.meta.volumeId) }
                                val cs = MaterialTheme.colorScheme
                                Box(Modifier.clickable { toggleRead(it) }) {
                                    when (st) {
                                        ReadStatus.Unread -> IconTag(Icons.Outlined.FiberNew, "Non lu", cs.primary, size = 22.dp)
                                        is ReadStatus.InProgress -> IconTag(Icons.Outlined.AutoStories, "En cours · page ${st.page + 1}/${it.meta.pageCount}", cs.tertiary, "${st.page + 1}/${it.meta.pageCount}")
                                        ReadStatus.Read -> IconTag(Icons.Outlined.DoneAll, "Lu", cs.onSurfaceVariant)
                                    }
                                }
                                Text("${it.meta.pageCount} pages · ${formatBytes(it.sizeBytes) ?: ""}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                        }
                        IconButton(onClick = { vm.reading = ReaderTarget(it.meta.volumeId, title) }) { Icon(Icons.Outlined.PlayArrow, contentDescription = "Lire", tint = MaterialTheme.colorScheme.primary) }
                        IconButton(onClick = { toDelete = it }) { Icon(Icons.Outlined.Delete, contentDescription = "Supprimer la copie") }
                    }
                    HorizontalDivider(Modifier.padding(start = 76.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            if (all.isEmpty() && mgr.active.isEmpty()) {
                item { EmptyState("Rien hors ligne", "Dans la fiche d'un tome, touchez « Télécharger hors ligne » pour le lire sans réseau.") }
            }
        }
    }

    menuFor?.let { item ->
        val isRead = vm.reads.status(item.meta.volumeId) == ReadStatus.Read
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text(listOfNotNull(item.meta.seriesTitle, item.meta.label).joinToString(" · ").ifBlank { item.meta.title ?: "Album" }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    TextButton(onClick = { menuFor = null; toggleRead(item) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(if (isRead) Icons.Outlined.FiberNew else Icons.Outlined.DoneAll, contentDescription = null)
                        Spacer(Modifier.width(12.dp))
                        Text(if (isRead) "Marquer comme non lu" else "Marquer comme lu", Modifier.weight(1f))
                    }
                    TextButton(onClick = { menuFor = null; toDelete = item }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(12.dp))
                        Text("Supprimer la copie hors ligne", Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { menuFor = null }) { Text("Fermer") } },
        )
    }

    groupToDelete?.let { g ->
        AlertDialog(
            onDismissRequest = { groupToDelete = null },
            title = { Text("Supprimer la série ?") },
            text = {
                Text("${g.title}\n${g.items.size} album(s) seront supprimés de l'appareil, ${formatBytes(g.items.sumOf { it.sizeBytes }) ?: ""} libérés. Ils restent sur Bullarr.")
            },
            confirmButton = {
                TextButton(onClick = { g.items.forEach { mgr.delete(it.meta.volumeId) }; groupToDelete = null }) {
                    Text("Supprimer ${g.items.size} album(s)", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { groupToDelete = null }) { Text("Annuler") } },
        )
    }
    toDelete?.let { it ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Supprimer la copie ?") },
            text = { Text("${it.meta.seriesTitle ?: "Album"} ${it.meta.label ?: ""}\n${formatBytes(it.sizeBytes) ?: ""} seront libérés. L'album reste sur Bullarr.") },
            confirmButton = { TextButton(onClick = { mgr.delete(it.meta.volumeId); toDelete = null }) { Text("Supprimer", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Annuler") } },
        )
    }
}

/** Miniature d'un album hors ligne pour la grille (style Bibliothèque). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OfflineCell(
    item: OfflineStore.Item,
    coverFile: File,
    status: ReadStatus,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val white = Color.White
    val bmp by produceState<Bitmap?>(null, coverFile) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(coverFile.path, o)
                var s = 1
                while (o.outWidth / (s * 2) >= 360) s *= 2
                BitmapFactory.decodeFile(coverFile.path, BitmapFactory.Options().apply { inSampleSize = s })
            }.getOrNull()
        }
    }
    val totalPages = item.meta.pageCount.coerceAtLeast(1)
    val fraction = when (status) {
        ReadStatus.Unread -> 0f
        is ReadStatus.InProgress -> ((status.page + 1).toFloat() / totalPages).coerceIn(0f, 1f)
        ReadStatus.Read -> 1f
    }
    val pill = when (status) {
        ReadStatus.Read -> "Lu" to Color(0xEE16A37A)
        is ReadStatus.InProgress -> "En cours" to Color(0xEED9383A)
        ReadStatus.Unread -> null
    }
    val badgeText = when (status) {
        ReadStatus.Read -> "✓ $totalPages p."
        is ReadStatus.InProgress -> "${status.page + 1} / $totalPages"
        ReadStatus.Unread -> "$totalPages p."
    }
    val label = item.meta.label?.takeIf { it.isNotBlank() } ?: item.meta.title ?: "Album ${item.meta.volumeId}"

    Column(
        Modifier.clip(RoundedCornerShape(10.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.72f).shadow(3.dp, RoundedCornerShape(10.dp))
                .clip(RoundedCornerShape(10.dp)).background(cs.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val b = bmp
            if (b != null) Image(b.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(Icons.Outlined.MenuBook, contentDescription = null, tint = cs.outline)
            if (pill != null) {
                Row(
                    Modifier.align(Alignment.TopStart).padding(6.dp)
                        .background(pill.second, CircleShape)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(5.dp).background(white, CircleShape))
                    Text(pill.first, color = white, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            Box(
                Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .background(if (status == ReadStatus.Read) Color(0xE62563EB) else Color(0xD60F121A), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(badgeText, color = white, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            if (fraction > 0f) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.35f))) {
                    Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(cs.primary))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp, modifier = Modifier.padding(horizontal = 2.dp))
        val sub = item.meta.title?.takeIf { it != item.meta.seriesTitle && it != label } ?: formatBytes(item.sizeBytes).orEmpty()
        if (sub.isNotBlank()) {
            Text(sub, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 4.dp))
        }
    }
}

/** Miniature : première page de la copie locale. */
@Composable
private fun Thumb(file: File) {
    val bmp by produceState<Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, o)
                var s = 1
                while (o.outWidth / (s * 2) >= 200) s *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s })
            }.getOrNull()
        }
    }
    Box(
        Modifier.size(44.dp, 61.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(Icons.Outlined.MenuBook, contentDescription = null, tint = MaterialTheme.colorScheme.outline)
    }
}

/** Bouton d'état hors ligne d'un tome, partagé par la fiche du tome et le one-shot. */
@Composable
fun OfflineButton(vm: AppViewModel, volumeId: Int, title: String, modifier: Modifier = Modifier, iconOnly: Boolean = false) {
    val mgr = vm.offline
    val progress = mgr.active[volumeId]
    val done = mgr.isDownloaded(volumeId)
    var confirm by remember { mutableStateOf(false) }
    when {
        progress != null -> Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            androidx.compose.material3.OutlinedButton(
                onClick = { if (progress.error != null) mgr.start(volumeId, title) else mgr.cancel(volumeId) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (progress.error != null) Text("Réessayer le téléchargement")
                else Text(if (progress.total > 0) "Téléchargement ${progress.done}/${progress.total} · Arrêter" else "Préparation… · Arrêter")
            }
            progress.error?.let { ErrorCard(it) }
        }
        iconOnly && done -> WithTip("Supprimer la copie hors ligne") {
            androidx.compose.material3.FilledTonalIconButton(onClick = { confirm = true }) { Icon(Icons.Outlined.Delete, contentDescription = "Supprimer la copie hors ligne") }
        }
        iconOnly -> WithTip("Télécharger hors ligne") {
            androidx.compose.material3.FilledTonalIconButton(onClick = { mgr.start(volumeId, title) }) { Icon(Icons.Outlined.DownloadForOffline, contentDescription = "Télécharger hors ligne") }
        }
        done -> androidx.compose.material3.OutlinedButton(onClick = { confirm = true }, modifier = modifier) {
            Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
            Text("Supprimer la copie hors ligne")
        }
        else -> androidx.compose.material3.OutlinedButton(onClick = { mgr.start(volumeId, title) }, modifier = modifier) {
            Icon(Icons.Outlined.DownloadForOffline, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
            Text("Télécharger hors ligne")
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Supprimer la copie ?") },
        text = { Text("$title\nL'album reste sur Bullarr ; seule la copie de l'appareil est supprimée.") },
        confirmButton = { TextButton(onClick = { mgr.delete(volumeId); confirm = false }) { Text("Supprimer", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annuler") } },
    )
}

/** Icône d'état hors ligne d'une ligne d'album : télécharger, progression (appui = arrêter), copie présente (appui = supprimer). */
@Composable
fun OfflineIcon(vm: AppViewModel, volumeId: Int, title: String) {
    val mgr = vm.offline
    val progress = mgr.active[volumeId]
    val done = mgr.isDownloaded(volumeId)
    var confirm by remember { mutableStateOf(false) }
    var showError by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    if (showError && progress?.error != null) OfflineErrorDialog(
        listOf(title to progress.error),
        onRetry = { showError = false; mgr.start(volumeId, title) },
        onDismiss = { showError = false },
        onGiveUp = { showError = false; mgr.cancel(volumeId) },
    )
    when {
        progress != null && progress.paused -> IconButton(onClick = { mgr.resume(volumeId) }) {
            Icon(Icons.Outlined.PauseCircle, contentDescription = "En pause — reprendre", tint = cs.primary)
        }
        progress != null && progress.error == null -> IconButton(onClick = { mgr.cancel(volumeId) }) {
            Box(contentAlignment = Alignment.Center) {
                if (progress.done > 0 && progress.total > 0) androidx.compose.material3.CircularProgressIndicator(
                    progress = { progress.done.toFloat() / progress.total },
                    modifier = Modifier.size(24.dp), strokeWidth = 2.dp,
                ) else androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                Icon(Icons.Outlined.Close, contentDescription = "Arrêter le téléchargement", modifier = Modifier.size(12.dp))
            }
        }
        progress != null -> IconButton(onClick = { showError = true }) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = "Téléchargement en erreur — détails", tint = cs.error)
        }
        done -> IconButton(onClick = { confirm = true }) {
            Icon(Icons.Outlined.OfflinePin, contentDescription = "Disponible hors ligne — supprimer la copie", tint = cs.primary)
        }
        else -> IconButton(onClick = { mgr.start(volumeId, title) }) {
            Icon(Icons.Outlined.DownloadForOffline, contentDescription = "Télécharger hors ligne")
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Supprimer la copie ?") },
        text = { Text("$title\nL'album reste sur Bullarr ; seule la copie de l'appareil est supprimée.") },
        confirmButton = { TextButton(onClick = { mgr.delete(volumeId); confirm = false }) { Text("Supprimer", color = cs.error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annuler") } },
    )
}

/** Un tome possédé d'une série : identifiant, titre affiché, nombre de pages connu. */
data class OfflineVolume(val id: Int, val title: String, val pages: Int?)

/**
 * Icône unique de l'en-tête d'une série, à côté de son statut : télécharger tous les albums,
 * suivre l'avancement (appui = tout arrêter) ou, une fois tout copié, supprimer les copies.
 */
@Composable
fun SeriesOfflineIcon(vm: AppViewModel, volumes: List<OfflineVolume>) {
    if (volumes.isEmpty()) return
    val mgr = vm.offline
    val cs = MaterialTheme.colorScheme
    val downloaded = volumes.count { mgr.isDownloaded(it.id) }
    val running = volumes.filter { mgr.active[it.id]?.error == null && mgr.active.containsKey(it.id) }
    val failed = volumes.filter { mgr.active[it.id]?.error != null }
    val todo = volumes.filter { !mgr.isDownloaded(it.id) && !mgr.active.containsKey(it.id) }
    var confirm by remember { mutableStateOf(false) }
    var showError by remember { mutableStateOf(false) }
    if (showError && failed.isNotEmpty()) OfflineErrorDialog(
        failed.map { it.title to (mgr.active[it.id]?.error ?: "") },
        onRetry = { showError = false; failed.forEach { mgr.start(it.id, it.title) } },
        onDismiss = { showError = false },
        onGiveUp = { showError = false; failed.forEach { mgr.cancel(it.id) } },
    )
    // Estimation : ~1 Mo par page quand le nombre de pages est connu, 40 pages sinon.
    val estimate = todo.sumOf { (it.pages ?: 40) * 1_000_000L }

    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = {
                when {
                    running.isNotEmpty() -> running.forEach { mgr.cancel(it.id) }
                    failed.isNotEmpty() -> showError = true
                    else -> confirm = true
                }
            },
            modifier = Modifier.size(32.dp),
        ) {
            when {
                running.isNotEmpty() -> Box(contentAlignment = Alignment.Center) {
                    val total = volumes.sumOf { mgr.active[it.id]?.total ?: 0 }.coerceAtLeast(1)
                    val done = volumes.sumOf { mgr.active[it.id]?.done ?: 0 }
                    if (done > 0) androidx.compose.material3.CircularProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    else androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Icon(Icons.Outlined.Close, contentDescription = "Arrêter les téléchargements", modifier = Modifier.size(11.dp))
                }
                failed.isNotEmpty() -> Icon(Icons.Outlined.ErrorOutline, contentDescription = "Téléchargements en erreur — détails", tint = cs.error)
                todo.isEmpty() -> Icon(Icons.Outlined.OfflinePin, contentDescription = "Tous les albums sont hors ligne — supprimer les copies", tint = cs.primary)
                else -> Icon(Icons.Outlined.DownloadForOffline, contentDescription = "Télécharger tous les albums hors ligne")
            }
        }
        // Compteur discret : « 3/12 » albums copiés.
        if (downloaded > 0 || running.isNotEmpty()) {
            Text("$downloaded/${volumes.size}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
    }

    if (confirm && todo.isNotEmpty()) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Tout télécharger hors ligne ?") },
        text = { Text("${todo.size} album(s), environ ${formatBytes(estimate) ?: ""} (estimation). Les téléchargements continuent tant que l'app est ouverte.") },
        confirmButton = { TextButton(onClick = { todo.forEach { mgr.start(it.id, it.title) }; confirm = false }) { Text("Télécharger") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annuler") } },
    )
    if (confirm && todo.isEmpty()) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Supprimer les copies ?") },
        text = { Text("$downloaded album(s) seront supprimés de l'appareil. Ils restent sur Bullarr.") },
        confirmButton = { TextButton(onClick = { volumes.forEach { mgr.delete(it.id) }; confirm = false }) { Text("Supprimer", color = cs.error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annuler") } },
    )
}

private fun OfflineStore.Item.searchKey(): String =
    normalize(listOfNotNull(meta.seriesTitle, meta.label, meta.title).joinToString(" "))

private data class OfflineGroup(val key: String, val title: String, val items: List<OfflineStore.Item>)

/** Premier nombre d'un libellé (« Tome 12 » → 12) pour trier les albums dans l'ordre de la série. */
private fun numberOf(label: String?): Int = label?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() } ?: Int.MAX_VALUE

/** Détail des erreurs de téléchargement (le message du serveur ou du réseau), avec réessai. */
@Composable
private fun OfflineErrorDialog(errors: List<Pair<String, String>>, onRetry: () -> Unit, onDismiss: () -> Unit, onGiveUp: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(if (errors.size > 1) "${errors.size} téléchargements en erreur" else "Téléchargement en erreur") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                errors.distinctBy { it.second }.take(4).forEach { (t, e) ->
                    Text(if (errors.size > 1) "$t\n$e" else e, style = MaterialTheme.typography.bodyMedium)
                }
                if (errors.map { it.second }.distinct().size > 4) Text("…", style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onRetry) { Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.padding(end = 6.dp)); Text("Réessayer") } },
        dismissButton = { TextButton(onClick = onGiveUp) { Text("Abandonner") } },
    )
}
