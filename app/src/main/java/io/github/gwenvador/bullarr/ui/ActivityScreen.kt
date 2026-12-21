package io.github.gwenvador.bullarr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MoveToInbox
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sync
import io.github.gwenvador.bullarr.ui.IconButton
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import io.github.gwenvador.bullarr.ui.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.gwenvador.bullarr.data.ActivityStatus
import io.github.gwenvador.bullarr.data.DownloadItem
import io.github.gwenvador.bullarr.data.PendingDownload
import io.github.gwenvador.bullarr.data.formatBytes
import io.github.gwenvador.bullarr.data.formatDuration
import io.github.gwenvador.bullarr.data.parseActivity
import io.github.gwenvador.bullarr.data.readable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.viewModelScope
import org.json.JSONObject
import io.github.gwenvador.bullarr.data.objects
import io.github.gwenvador.bullarr.data.int
import io.github.gwenvador.bullarr.data.str
import io.github.gwenvador.bullarr.data.WaitingFile
import androidx.compose.material.icons.outlined.CollectionsBookmark

/** Rejoue [block] toutes les [intervalMs] tant que l'écran est visible (pas en arrière-plan). */
@Composable
fun Polling(intervalMs: Long, key: Any? = Unit, block: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, key) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                block()
                delay(intervalMs)
            }
        }
    }
}

private val CONTROLLABLE = setOf("qbittorrent", "amule", "telegram")

@Composable
fun ActivityScreen(vm: AppViewModel, snackbar: SnackbarHostState) {
    val api = vm.api ?: return
    var status by remember { mutableStateOf<ActivityStatus?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var failures by remember { mutableStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val importInfo = rememberImportInfo(vm)

    suspend fun refresh() {
        try {
            status = parseActivity(api.getObject("api/activity/status"))
            error = null; failures = 0
        } catch (e: Exception) {
            // Une coupure passagère (toutes les 4 s) ne doit pas faire clignoter une erreur.
            failures++
            if (failures >= 2 || status == null) error = e.readable()
        }
    }
    Polling(4000, api) { refresh() }

    // Fichier en attente à supprimer du disque : nom affiché, chemin sur le serveur.
    var fileToDelete by remember { mutableStateOf<Pair<String, String>?>(null) }
    fileToDelete?.let { (name, path) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { fileToDelete = null },
            title = { Text("Supprimer ce fichier ?") },
            text = { Text("$name\n\nIl est effacé du dossier d'import, sans être importé.") },
            confirmButton = {
                TextButton(onClick = {
                    fileToDelete = null
                    scope.launch {
                        try { deleteWaitingFile(api, path); snackbar.showSnackbar("Fichier supprimé"); importInfo.reload() }
                        catch (e: Exception) { snackbar.showSnackbar(e.readable()) }
                    }
                }) { Text("Supprimer") }
            },
            dismissButton = { TextButton(onClick = { fileToDelete = null }) { Text("Annuler") } },
        )
    }
    var toDelete by remember { mutableStateOf<Pair<String, suspend () -> Unit>?>(null) }
    toDelete?.let { (label, run) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Supprimer ce téléchargement ?") },
            text = { Text("$label\n\nIl est annulé chez le client et retiré de la file de Bullarr.") },
            confirmButton = {
                TextButton(onClick = {
                    toDelete = null
                    scope.launch {
                        try { run(); snackbar.showSnackbar("Téléchargement supprimé"); refresh() }
                        catch (e: Exception) { snackbar.showSnackbar(e.readable()) }
                    }
                }) { Text("Supprimer") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Annuler") } },
        )
    }
    // Ligne suivie par Bullarr : /pending/remove (annule aussi chez le client) ; sinon suppression directe chez le client.
    val removeUrls = mapOf("qbittorrent" to "api/qbittorrent/remove", "rtorrent" to "api/rtorrent/remove",
        "deluge" to "api/deluge/remove", "amule" to "api/emule/remove", "shelfmark" to "api/shelfmark/remove")

    fun control(trackingId: Int, action: String) {
        busy = trackingId
        scope.launch {
            try {
                api.postObject(
                    "api/activity/download-control",
                    JSONObject().put("tracking_id", trackingId).put("action", action),
                )
                snackbar.showSnackbar(
                    when (action) { "pause" -> "Mis en pause"; "resume" -> "Reprise demandée"; else -> "Passé en premier" },
                )
                refresh()
            } catch (e: Exception) {
                snackbar.showSnackbar(e.readable())
            } finally {
                busy = null
            }
        }
    }

    // Sélection multiple (appui long) : suppression groupée des téléchargements choisis.
    var selected by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var confirmBatch by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = selected.isNotEmpty()) { selected = emptyList() }
    fun toggle(key: String) { selected = if (key in selected) selected - key else selected + key }
    val deleters = HashMap<String, suspend () -> Unit>()
    val trackers = HashMap<String, Int>()
    val names = HashMap<String, String>()
    var assigning by remember { mutableStateOf(false) }
    var confirmImport by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    // Import manuel en arrière-plan (portée du ViewModel : il survit à un changement d'écran) ;
    // une petite carte le signale en haut de la liste et le résultat s'affiche en toast à la fin.
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    fun runImport(work: suspend () -> String) {
        importing = true
        vm.viewModelScope.launch {
            val message = try { RunningActions.track("Import manuel") { work() } } catch (e: Exception) { e.readable() }
            importing = false
            android.widget.Toast.makeText(appContext, message, android.widget.Toast.LENGTH_LONG).show()
            runCatching { refresh() }
        }
    }
    var adding by remember { mutableStateOf(false) }
    var assignVolume by remember { mutableStateOf<Int?>(null) }
    var addingFor by remember { mutableStateOf<List<Int>>(emptyList()) }
    // Appui sur un album dont l'import échoue : ouvre directement la résolution (série / tome / import).
    var resolving by remember { mutableStateOf<Pair<Int, String>?>(null) }
    // « Tome à préciser » : la série est connue, on la présélectionne et on ne demande que le numéro.
    // Sections repliables (gardées tant que l'écran existe).
    var hidePending by rememberSaveable { mutableStateOf(false) }
    var hideActive by rememberSaveable { mutableStateOf(false) }
    var resolvingHint by remember { mutableStateOf<Pair<Int, String>?>(null) }
    // Fichier en attente d'import à corriger seul (un pack en contient plusieurs : ne pas toucher au suivi commun).
    var resolvingFile by remember { mutableStateOf<Pair<String, WaitingDetail>?>(null) }
    fun assign(seriesId: Int, target: VolumeTarget?, only: List<Int>? = null, importNow: Boolean = false) {
        val ids = only ?: selected.mapNotNull { trackers[it] }
        selected = emptyList()
        scope.launch {
            var failed: String? = null
            ids.forEach { tid ->
                try {
                    api.postObject("api/activity/update-tracking", JSONObject().put("tracking_id", tid).put("series_id", seriesId).also { target?.putInto(it) })
                } catch (e: Exception) { failed = e.readable() }
            }
            if (importNow && failed == null) {
                // Assigné puis importé tout de suite (comme « Importer » sur la sélection).
                runImport { manualImport(api, ids.toSet(), target) }
            } else {
                snackbar.showSnackbar(failed ?: "${ids.size} téléchargement(s) assigné(s)")
                refresh()
            }
        }
    }
    // Même série pour plusieurs suivis, chacun avec son tome.
    fun assignEach(seriesId: Int, targets: List<Pair<Int, VolumeTarget?>>, importNow: Boolean) {
        selected = emptyList()
        scope.launch {
            var failed: String? = null
            targets.forEach { (tid, target) ->
                try {
                    api.postObject("api/activity/update-tracking", JSONObject().put("tracking_id", tid).put("series_id", seriesId).also { target?.putInto(it) })
                } catch (e: Exception) { failed = e.readable() }
            }
            if (importNow && failed == null) runImport { manualImport(api, targets.map { it.first }.toSet()) }
            else { snackbar.showSnackbar(failed ?: "${targets.size} téléchargement(s) assigné(s)"); refresh() }
        }
    }
    status?.let { st ->
        st.clients.forEach { c -> c.items.forEach { item ->
            val key = "a-${c.client}-${item.clientId ?: item.name}"
            val tid = item.trackingId
            names[key] = item.seriesTitle ?: item.name
            if (tid != null) trackers[key] = tid
            if (tid != null) deleters[key] = { api.postObject("api/activity/pending/remove", JSONObject().put("id", tid)); Unit }
            else if (item.clientId != null && c.client in removeUrls) deleters[key] = { api.postObject(removeUrls.getValue(c.client), JSONObject().put("id", item.clientId).put("name", item.name)); Unit }
        } }
        st.pending.forEach { p -> trackers["p-${p.id}"] = p.id; names["p-${p.id}"] = p.seriesTitle ?: p.title }
        st.pending.forEach { p -> deleters["p-${p.id}"] = { api.postObject("api/activity/pending/remove", JSONObject().put("id", p.id)); Unit } }
    }
    // Fichiers en attente d'import : sélectionnables seulement s'ils ont un téléchargement suivi.
    importInfo.counts?.waiting.orEmpty().forEach { w ->
        val tid = w.trackingId ?: return@forEach
        trackers["w-${w.key}"] = tid
        names["w-${w.key}"] = w.filename
        importInfo.waitingDetail[waitingKey(w.trackingId, w.filename)]?.filepath?.let { path -> deleters["w-${w.key}"] = { deleteWaitingFile(api, path) } }
    }
    if (confirmImport) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmImport = false },
        title = { Text(if (selected.count { it in trackers } > 1) "Importer ces albums ?" else "Importer cet album ?") },
        text = {
            val toConvert = selected.any { k -> trackers[k]?.let { it in importInfo.blocked } == true }
            Text(if (toConvert) "Les fichiers JPG seront convertis en CBZ." else "Les fichiers prêts seront importés dans leur série.")
        },
        confirmButton = {
            TextButton(onClick = {
                confirmImport = false
                val ids = selected.mapNotNull { trackers[it] }.toSet(); selected = emptyList()
                runImport { manualImport(api, ids) }
            }) { Text("Importer") }
        },
        dismissButton = { TextButton(onClick = { confirmImport = false }) { Text("Annuler") } },
    )
    // Plusieurs téléchargements cochés : la série est choisie une seule fois pour tous ;
    // chacun garde son propre tome, lu dans son nom (sinon trouvé à l'import).
    if (assigning) {
        val items = selected.mapNotNull { k -> trackers[k]?.let { it to (names[k] ?: "") } }.distinctBy { it.first }
        AssignSeriesDialog(vm, items.size, guessSeriesName(items.firstOrNull()?.second),
            bulkItems = items.map { it.second to tomeFromName(it.second) },
            onDismiss = { assigning = false },
            onAddNew = { addingFor = items.map { it.first }; adding = true },
            onPick = { sid, vol, now ->
                if (items.size == 1) assign(sid, vol, only = items.map { it.first }, importNow = now)
                else assignEach(sid, items.map { (tid, name) -> tid to tomeFromName(name)?.let { VolumeTarget(VolumeKind.Tome, it) } }, now)
            })
    }
    resolving?.let { (tid, name) ->
        val file = resolvingFile
        AssignSeriesDialog(vm, 1, guessSeriesName(name), onDismiss = { resolving = null },
            title = "Assigner", initialSeriesId = resolvingHint?.first?.takeIf { it > 0 },
            fileName = file?.first ?: name,
            fileTitle = (file?.first ?: name).substringBeforeLast('.').substringBefore(" - "),
            importOnly = file != null,
            onAddNew = { addingFor = listOf(tid); resolving = null; adding = true },
            onPick = { sid, vol, now ->
                resolving = null
                if (file != null) runImport { manualImport(api, setOf(tid), vol, onlyPath = file.second.filepath, seriesId = sid) }
                else assign(sid, vol, only = listOf(tid), importNow = now)
            })
    }
    if (adding) SeriesAddDialog(vm, onDismiss = { adding = false }, initialQuery = guessSeriesName((selected.firstOrNull()?.let { names[it] }) ?: addingFor.firstOrNull()?.let { t -> names.entries.firstOrNull { trackers[it.key] == t }?.value }), onAdded = { sid, _ -> assign(sid, null, addingFor) })
    if (confirmBatch) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmBatch = false },
        title = { Text("Supprimer ${selected.size} téléchargement(s) ?") },
        text = { Text("Ils sont annulés chez le client et retirés de la file de Bullarr.") },
        confirmButton = {
            TextButton(onClick = {
                confirmBatch = false
                val keys = selected; selected = emptyList()
                scope.launch {
                    var failed: String? = null
                    keys.forEach { k -> try { deleters[k]?.invoke() } catch (e: Exception) { failed = e.readable() } }
                    snackbar.showSnackbar(failed ?: "${keys.size} téléchargement(s) supprimé(s)")
                    refresh()
                }
            }) { Text("Supprimer") }
        },
        dismissButton = { TextButton(onClick = { confirmBatch = false }) { Text("Annuler") } },
    )
    val selectionMode = selected.isNotEmpty()
    Column(Modifier.fillMaxSize()) {
        // Barre de sélection épinglée en haut : reste visible pendant le défilement avec libellés clairs.
        if (selectionMode) {
            val cs = MaterialTheme.colorScheme
            val allSelected = deleters.isNotEmpty() && selected.size >= deleters.size
            val canTrack = selected.any { it in trackers }
            val singleSeries = selected.singleOrNull()?.let { key -> importInfo.counts?.waiting.orEmpty().firstOrNull { "w-${it.key}" == key } }
                ?.let { w -> importInfo.waitingDetail[waitingKey(w.trackingId, w.filename)] }
                ?.let { d -> d.seriesId?.let { sid -> sid to (d.seriesTitle ?: "") } }
            androidx.compose.material3.Surface(
                color = cs.surfaceContainerHigh,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { selected = emptyList() }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Outlined.Close, contentDescription = "Annuler la sélection")
                        }
                        Text(
                            "${selected.size} sélectionné${if (selected.size > 1) "s" else ""}",
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, modifier = Modifier.weight(1f).padding(start = 4.dp),
                        )
                        TextButton(
                            onClick = { selected = if (allSelected) emptyList() else deleters.keys.toList() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Outlined.SelectAll, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (allSelected) "Aucun" else "Tout (${deleters.size})")
                        }
                        IconButton(onClick = { confirmBatch = true }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Supprimer la sélection", tint = cs.error)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.FilledTonalButton(
                            onClick = { confirmImport = true }, enabled = canTrack,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Outlined.MoveToInbox, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Importer", style = MaterialTheme.typography.labelLarge)
                        }
                        androidx.compose.material3.OutlinedButton(
                            onClick = { assigning = true }, enabled = canTrack,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Assigner", style = MaterialTheme.typography.labelLarge)
                        }
                        if (singleSeries != null) {
                            androidx.compose.material3.OutlinedButton(
                                onClick = { vm.openSeriesById(singleSeries.first, singleSeries.second) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(34.dp),
                            ) {
                                Icon(Icons.Outlined.CollectionsBookmark, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Série", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = cs.outlineVariant)
        }
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshing = true; scope.launch { refresh(); refreshing = false } },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (importing) item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Import manuel en cours…", style = MaterialTheme.typography.titleSmall)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
            importItems(importInfo)
            fun androidx.compose.foundation.lazy.LazyListScope.pendingItems(list: List<io.github.gwenvador.bullarr.data.PendingDownload>) =
                items(list, key = { "p-${it.id}" }) { p ->
                    PendingCard(
                        p, problem = importInfo.blocked[p.id], selected = "p-${p.id}" in selected,
                        onLongClick = { toggle("p-${p.id}") },
                        onTap = {
                            if (selected.isNotEmpty()) toggle("p-${p.id}")
                            else if (pendingTodo(p, importInfo.blocked[p.id]) != null) {
                                resolvingHint = when {
                                    p.status == "completed" && p.needsVolume && p.seriesId != null -> p.seriesId to "Préciser le tome"
                                    p.status == "completed" && p.needsVolume -> -1 to "Préciser la série et le tome"
                                    p.status == "completed" && p.needsSeries -> -1 to "Préciser la série"
                                    else -> null
                                }
                                resolvingFile = null
                                resolving = p.id to (p.seriesTitle ?: p.title)
                            }
                        },
                        controllable = p.status == "pending" && p.client in CONTROLLABLE &&
                            (p.client == "telegram" || p.clientItemId != null),
                        busy = busy == p.id,
                        onAction = { a -> control(p.id, a) },
                        onDelete = {
                            toDelete = p.title to suspend { api.postObject("api/activity/pending/remove", JSONObject().put("id", p.id)); Unit }
                        },
                    )
                }
            // Deux sections seulement : « À traiter » (ce qui attend une action de votre part :
            // fichiers sur le disque et téléchargements à corriger), puis « En cours » (le reste).
            val stNow = status
            val activeTids = stNow?.clients.orEmpty().flatMap { c -> c.items.mapNotNull { it.trackingId } }.toSet()
            val onDiskTids = importInfo.counts?.waiting.orEmpty().mapNotNull { it.trackingId }.toSet()
            // Un même téléchargement n'apparaît qu'une fois : chez le client s'il y est encore, sinon dans le suivi.
            val pendingRest = stNow?.pending.orEmpty().filter { it.id !in onDiskTids && it.id !in activeTids }
            val pendingTodoList = pendingRest.filter { pendingTodo(it, importInfo.blocked[it.id]) != null }
            val pendingQuiet = pendingRest - pendingTodoList.toSet()
            val waitingFiles = importInfo.counts?.waiting.orEmpty()
            val todoCount = waitingFiles.size + pendingTodoList.size
            if (todoCount > 0) item { SectionTitle("À traiter", todoCount, open = !hidePending, onToggle = { hidePending = !hidePending }) }
            waitingFiles.takeIf { it.isNotEmpty() && !hidePending }?.let { waiting ->
                items(waiting, key = { "w-${it.key}" }) { w ->
                    WaitingCard(
                        w, detail = importInfo.waitingDetail[waitingKey(w.trackingId, w.filename)],
                        selected = "w-${w.key}" in selected,
                        selectionMode = selectionMode,
                        onLongClick = { if (w.trackingId != null) toggle("w-${w.key}") },
                        onTap = {
                            if (selected.isNotEmpty()) { if (w.trackingId != null) toggle("w-${w.key}") }
                            else {
                                val d = importInfo.waitingDetail[waitingKey(w.trackingId, w.filename)]
                                if (w.trackingId != null && d != null) {
                                    // Série déjà validée : présélectionnée, il ne reste qu'à choisir le tome de CE fichier.
                                    resolvingHint = d.seriesId?.let { it to "Assigner" }
                                    resolvingFile = if (d.filepath != null) w.filename to d else null
                                    resolving = w.trackingId to (d.seriesTitle ?: w.filename)
                                }
                            }
                        },
                        onRetry = { path -> retryImportFile(api, path) { importInfo.reload() } },
                        onImport = { d ->
                            val tid = w.trackingId ?: return@WaitingCard
                            runImport { manualImport(api, setOf(tid), onlyPath = d.filepath) }
                        },
                        onFix = { d ->
                            val tid = w.trackingId ?: return@WaitingCard
                            resolvingHint = d.seriesId?.let { it to "Assigner" }
                            resolvingFile = if (d.filepath != null) w.filename to d else null
                            resolving = tid to (d.seriesTitle ?: w.filename)
                        },
                        onDelete = { d -> d.filepath?.let { fileToDelete = w.filename to it } },
                    )
                }
            }
            if (!hidePending) pendingItems(pendingTodoList)
            // Données déjà affichées : simple ligne discrète ; grosse carte seulement si rien n'a pu être chargé.
            error?.let { e ->
                item {
                    if (status != null) InlineError("Connexion perdue · nouvel essai automatique", detail = e) { scope.launch { refresh() } }
                    else ErrorCard(e, onRetry = { scope.launch { refresh() } })
                }
            }
            val st = status
            if (st == null && error == null) item { EmptyState("Chargement…") }
            if (st != null) {
                val active = st.clients.flatMap { c -> c.items.map { c to it } }
                st.clients.filter { it.error != null }.forEach { c ->
                    item { InlineError("${c.label} injoignable", detail = c.error) }
                }
                item { SectionTitle("En cours", active.size + pendingQuiet.size, open = !hideActive, onToggle = { hideActive = !hideActive }) }
                if (active.isEmpty() && pendingQuiet.isEmpty() && !hideActive) item { Text("Aucun téléchargement actif chez les clients.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(if (hideActive) emptyList() else active, key = { "a-${it.first.client}-${it.second.clientId ?: it.second.name}" }) { (c, item) ->
                    val key = "a-${c.client}-${item.clientId ?: item.name}"
                    DownloadCard(
                        item, c.label, selected = key in selected,
                        onLongClick = { if (key in deleters) toggle(key) }, onTap = { if (selected.isNotEmpty() && key in deleters) toggle(key) },
                        controllable = item.trackingId != null && c.client in CONTROLLABLE,
                        busy = busy == item.trackingId,
                        onAction = { a -> item.trackingId?.let { control(it, a) } },
                        onDelete = if (item.trackingId != null || (item.clientId != null && c.client in removeUrls)) ({
                            toDelete = (item.name) to suspend {
                                val tid = item.trackingId
                                if (tid != null) api.postObject("api/activity/pending/remove", JSONObject().put("id", tid))
                                else api.postObject(removeUrls.getValue(c.client), JSONObject().put("id", item.clientId).put("name", item.name))
                                Unit
                            }
                        }) else null,
                    )
                }
                if (!hideActive) pendingItems(pendingQuiet)
            }
        }
        }
    }
}

@Composable
private fun SectionTitle(text: String, count: Int, open: Boolean? = null, onToggle: () -> Unit = {}) {
    if (open == null) {
        Text("$text ($count)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clickable(onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$text ($count)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Icon(
            if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = if (open) "Replier" else "Déplier",
        )
    }
}

private fun isPausedState(state: String?): Boolean {
    val s = state?.lowercase() ?: return false
    return "paus" in s || "stop" in s
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun DownloadCard(item: DownloadItem, clientLabel: String, selected: Boolean, onLongClick: () -> Unit, onTap: () -> Unit, controllable: Boolean, busy: Boolean, onAction: (String) -> Unit, onDelete: (() -> Unit)?) {
    Card(
        modifier = Modifier.selectable(selected, onLongClick, onTap),
        colors = CardDefaults.cardColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                listOfNotNull(item.seriesTitle, item.volume.ifBlank { null }).joinToString(" · ").ifBlank { item.name },
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            )
            Text(item.name, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(progress = { (item.progress / 100.0).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            val parts = listOfNotNull(
                String.format(java.util.Locale.FRANCE, "%.1f %%", item.progress),
                if (item.sizeBytes != null) "${formatBytes(item.downloadedBytes) ?: "0"} / ${formatBytes(item.sizeBytes)}" else null,
                item.speed?.takeIf { it > 0 }?.let { "${formatBytes(it)}/s" },
                formatDuration(item.eta)?.let { "reste $it" },
                item.state,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Logo(logoKey(clientLabel), clientLabel, 20.dp)
                if (!hasLogo(logoKey(clientLabel))) Text(clientLabel, style = MaterialTheme.typography.bodySmall)
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
            if (controllable || onDelete != null) {
                Controls(paused = isPausedState(item.state), busy = busy, onAction = onAction, controllable = controllable, onDelete = onDelete)
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun PendingCard(p: PendingDownload, problem: String?, selected: Boolean, onLongClick: () -> Unit, onTap: () -> Unit, controllable: Boolean, busy: Boolean, onAction: (String) -> Unit, onDelete: (() -> Unit)?) {
    Card(
        modifier = Modifier.selectable(selected, onLongClick, onTap),
        colors = CardDefaults.cardColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    listOfNotNull(p.seriesTitle, p.volume.ifBlank { null }).joinToString(" · ").ifBlank { p.title },
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
                val (label, icon, tint) = when {
                    problem != null -> Triple("Import impossible", Icons.Outlined.ErrorOutline, MaterialTheme.colorScheme.error)
                    p.status == "completed" && p.needsVolume && p.needsSeries -> Triple("Série et tome à préciser", Icons.Outlined.ErrorOutline, MaterialTheme.colorScheme.error)
                    p.status == "completed" && p.needsVolume -> Triple("Tome à préciser", Icons.Outlined.ErrorOutline, MaterialTheme.colorScheme.error)
                    p.status == "completed" && p.needsSeries -> Triple("Série à préciser", Icons.Outlined.ErrorOutline, MaterialTheme.colorScheme.error)
                    p.exhausted || p.status == "failed" -> Triple("Échec", Icons.Outlined.ErrorOutline, MaterialTheme.colorScheme.error)
                    else -> statusLabel(p)
                }
                StatusIcon(icon, label, tint, 22.dp)
            }
            Text(p.title, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            // Ce que Bullarr attend de nous, en clair (ou qu'il n'y a rien à faire).
            val todo = pendingTodo(p, problem)
            Text(
                todo?.let { "À faire : $it" } ?: pendingNothingToDo(p),
                style = MaterialTheme.typography.bodySmall, fontWeight = if (todo != null) FontWeight.SemiBold else FontWeight.Normal,
                color = if (todo != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val total = p.bytesTotal
            if (p.status == "pending" && total != null && total > 0) {
                val done = (p.bytesDownloaded ?: 0L).toFloat() / total
                LinearProgressIndicator(progress = { done.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
            val parts = listOfNotNull(
                if (total != null && total > 0) "${formatBytes(p.bytesDownloaded) ?: "0"} / ${formatBytes(total)}" else null,
                if (p.isPack) "pack" else null,
                if (p.exhausted) "tentatives épuisées" else null,
                p.createdAt?.take(16),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                p.client?.let { c ->
                    Logo(logoKey(c), c, 20.dp)
                    if (!hasLogo(logoKey(c))) Text(c, style = MaterialTheme.typography.bodySmall)
                }
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                // Sans pause ni reprise, la corbeille tient sur la ligne du client, à droite.
                if (!controllable && onDelete != null) DeleteButton(busy, onDelete)
            }
            if (controllable) Controls(paused = p.paused, busy = busy, onAction = onAction, controllable = true, onDelete = onDelete)
        }
    }
}

/** Action attendue de l'utilisateur pour ce téléchargement, ou null s'il n'y a rien à faire (mêmes cas que le site). */
private fun pendingTodo(p: PendingDownload, problem: String?): String? = when {
    problem != null -> "touchez pour corriger la série et le tome, ou sélectionnez-le pour l'import manuel."
    p.status == "completed" && p.needsVolume && p.needsSeries ->
        "ni la série ni le numéro du tome n'ont été reconnus. Touchez pour choisir la série (ou la créer) et indiquer le numéro."
    p.status == "completed" && p.needsVolume -> "le numéro du tome n'a pas été reconnu. Touchez pour l'indiquer."
    p.status == "completed" && p.needsSeries -> "aucune série n'est rattachée. Touchez pour choisir la série."
    p.exhausted || p.status == "failed" -> "le téléchargement a échoué. Touchez pour corriger, ou supprimez-le et relancez la recherche."
    else -> null
}

private fun pendingNothingToDo(p: PendingDownload): String = when {
    p.paused -> "En pause : reprenez-le quand vous voulez."
    p.status == "importing" -> "Import en cours, rien à faire."
    p.awaitingClosure -> "Pack traité, rien à faire : il disparaîtra tout seul dans quelques minutes."
    p.status == "completed" && p.localCopy == "absent" -> "Téléchargé, les fichiers arrivent sur le serveur : rien à faire."
    p.status == "completed" && p.localCopy == "settling" -> "Copie des fichiers en cours : rien à faire."
    p.status == "completed" -> "Téléchargé : l'import automatique le prend sous peu, rien à faire."
    else -> "Téléchargement en cours : rien à faire."
}

@Composable
private fun statusLabel(p: PendingDownload): Triple<String, ImageVector, androidx.compose.ui.graphics.Color> {
    val cs = MaterialTheme.colorScheme
    return when {
        p.paused -> Triple("En pause", Icons.Outlined.Pause, cs.tertiary)
        p.status == "completed" -> Triple("Prêt à importer", Icons.Outlined.CheckCircle, cs.secondary)
        p.status == "importing" -> Triple("Import en cours", Icons.Outlined.Sync, cs.primary)
        else -> Triple("En attente", Icons.Outlined.Schedule, cs.onSurfaceVariant)
    }
}

@Composable
private fun Controls(paused: Boolean, busy: Boolean, onAction: (String) -> Unit, controllable: Boolean, onDelete: (() -> Unit)?) {
    // Contrôles à gauche, corbeille à droite, à l'écart (action destructive).
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (controllable) {
        if (paused) ActionButton("Reprendre", Icons.Outlined.PlayArrow, busy) { onAction("resume") }
        else ActionButton("Pause", Icons.Outlined.Pause, busy) { onAction("pause") }
        ActionButton("En premier", Icons.Outlined.VerticalAlignTop, busy) { onAction("top") }
        if (!paused) {
            // L'état exact n'est pas toujours connu (aMule, Telegram) : la reprise reste accessible.
            ActionButton("Reprendre", Icons.Outlined.PlayArrow, busy) { onAction("resume") }
        }
        }
        if (onDelete != null) {
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            DeleteButton(busy, onDelete)
        }
    }
}

@Composable
private fun DeleteButton(busy: Boolean, onDelete: () -> Unit) {
    IconButton(onClick = onDelete, enabled = !busy) {
        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Supprimer", tint = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun ActionButton(label: String, icon: ImageVector, busy: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = !busy) { Icon(icon, contentDescription = label) }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun WaitingCard(
    w: WaitingFile, detail: WaitingDetail?, selected: Boolean, selectionMode: Boolean,
    onLongClick: () -> Unit, onTap: () -> Unit,
    onRetry: suspend (String) -> String,
    onImport: (WaitingDetail) -> Unit = {}, onFix: (WaitingDetail) -> Unit = {}, onDelete: (WaitingDetail) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var retrying by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().selectable(selected, onLongClick, onTap),
        shape = RoundedCornerShape(12.dp),
        border = if (selected) BorderStroke(2.dp, cs.primary) else BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) cs.primaryContainer.copy(alpha = 0.42f) else cs.surfaceContainer,
        ),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // En-tête : indicateur de sélection (si mode sélection), nom du fichier et taille.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (selectionMode) {
                    Icon(
                        if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = if (selected) "Sélectionné" else "Non sélectionné",
                        tint = if (selected) cs.primary else cs.onSurfaceVariant,
                        modifier = Modifier.padding(top = 1.dp).size(20.dp),
                    )
                }
                Text(
                    w.filename,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                detail?.sizeBytes?.let { bytes ->
                    formatBytes(bytes)?.let { sizeTxt ->
                        Text(
                            sizeTxt,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                val path = detail?.filepath
                val why = detail?.reason
                if (!selectionMode && path != null && why != null && (why.startsWith("Échec") || why.startsWith("Fichier"))) {
                    if (retrying) androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else IconButton(
                        onClick = {
                            retrying = true
                            scope.launch {
                                val msg = runCatching { onRetry(path) }.getOrElse { it.readable() }
                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                                retrying = false
                            }
                        },
                        modifier = Modifier.size(28.dp),
                    ) { Icon(Icons.Outlined.Refresh, contentDescription = "Réessayer l'import", modifier = Modifier.size(18.dp)) }
                }
            }
            // Badge série associée.
            if (detail != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val hasSeries = detail.seriesTitle != null
                    Box(
                        Modifier.clip(RoundedCornerShape(6.dp))
                            .background(if (hasSeries) cs.secondaryContainer.copy(alpha = 0.7f) else cs.surfaceVariant)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(
                            detail.seriesTitle ?: "Aucune série assignée",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasSeries) cs.onSecondaryContainer else cs.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // Raison compacte du blocage ou statut « prêt ».
            val reason = detail?.reason
            val problemText = when {
                w.trackingId == null -> "Pas de téléchargement suivi : à traiter sur la page Import du site"
                reason != null -> waitingProblem(detail)
                else -> "Prêt à importer"
            }
            Row(
                Modifier.fillMaxWidth()
                    .then(
                        if (reason != null) Modifier.clip(RoundedCornerShape(8.dp))
                            .background(cs.tertiaryContainer.copy(alpha = 0.25f))
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                        else Modifier,
                    ),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (reason != null) {
                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = cs.tertiary, modifier = Modifier.padding(top = 1.dp).size(15.dp))
                }
                Text(
                    problemText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (reason != null) cs.tertiary else cs.onSurfaceVariant,
                    maxLines = if (selectionMode) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Actions compactes (masquées en mode sélection pour garder la liste dense et lisible).
            if (!selectionMode && w.trackingId != null && detail?.filepath != null) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (detail.seriesId != null) {
                        androidx.compose.material3.FilledTonalButton(
                            onClick = { onImport(detail) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Outlined.MoveToInbox, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Importer", style = MaterialTheme.typography.labelLarge)
                        }
                        androidx.compose.material3.OutlinedButton(
                            onClick = { onFix(detail) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(if (detail.reason == null) "Modifier" else fixLabel(detail), style = MaterialTheme.typography.labelLarge)
                        }
                    } else {
                        androidx.compose.material3.FilledTonalButton(
                            onClick = { onFix(detail) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(fixLabel(detail), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { onDelete(detail) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Supprimer le fichier", tint = cs.error, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

/** Ce qui bloque le fichier, en une phrase concise (sans le suffixe redondant du serveur). */
private fun waitingProblem(d: WaitingDetail): String {
    val r = d.reason.orEmpty()
        .replace(Regex("""\s*[-–—]\s*vérifiez puis cliquez sur\s*«\s*Importer\s*»\.?""", RegexOption.IGNORE_CASE), "")
        .trim()
    return when {
        d.seriesId == null -> "Série inconnue : choisissez la série."
        "num" in r.lowercase() && "tome" in r.lowercase() -> "Numéro de tome introuvable : indiquez le tome."
        else -> r.ifBlank { "Vérification requise avant import." }
    }
}

private fun fixLabel(d: WaitingDetail): String = when {
    d.seriesId == null -> "Choisir la série"
    "tome" in d.reason.orEmpty().lowercase() -> "Indiquer le tome"
    else -> "Corriger"
}

/** Supprime du disque le fichier en attente [filepath], comme le bouton Supprimer de la page Import. */
private suspend fun deleteWaitingFile(api: io.github.gwenvador.bullarr.data.BullarrApi, filepath: String) {
    val file = api.getObject("api/import/state").optJSONArray("files").objects()
        .firstOrNull { it.str("filepath") == filepath }
        ?: throw io.github.gwenvador.bullarr.data.ApiException("Fichier introuvable sur le disque : rien à supprimer.")
    api.deleteObject(
        "api/import/file",
        JSONObject().put("import_root", file.str("import_root") ?: "").put("relative_path", file.str("relative_path") ?: "")
            .put("filename", file.str("filename") ?: "").put("client", file.str("client") ?: ""),
    )
}

private fun Modifier.selectable(selected: Boolean, onLongClick: () -> Unit, onTap: () -> Unit): Modifier =
    this.combinedClickable(onClick = onTap, onLongClick = onLongClick)

/** Nom de série probable à partir d'un nom de fichier de release (« Tomka.le.gitan.FR.[JPG]-NOTAG » → « Tomka le gitan »). */
private fun guessSeriesName(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    var t = raw.replace(Regex("\\[[^]]*]|\\([^)]*\\)"), " ").replace(Regex("-[A-Za-z0-9]+$"), "")
    t = t.replace('.', ' ').replace('_', ' ')
    // « Série - Titre de l'album - Intégral » : la série est la première partie.
    t = t.substringBefore(" - ")
    val noise = setOf("fr", "french", "notag", "cbz", "cbr", "pdf", "scan", "comics", "bd", "ebook", "hd", "jpg")
    return t.split(Regex("\\s+")).filter { it.isNotBlank() && it.lowercase() !in noise }.joinToString(" ").trim()
}

/**
 * Import manuel des téléchargements suivis [trackingIds] (comme la page /import du web) : les dossiers de pages
 * en vrac sont convertis en CBZ, puis les fichiers prêts sont importés (POST /api/import/execute).
 * Renvoie un résumé lisible, avec le détail de chaque échec.
 */
private suspend fun manualImport(
    api: io.github.gwenvador.bullarr.data.BullarrApi, trackingIds: Set<Int>, target: VolumeTarget? = null,
    /** Un seul fichier (chemin sur le serveur) : les autres fichiers du même suivi ne bougent pas. */
    onlyPath: String? = null,
    /** Série choisie pour ce fichier, si elle diffère de celle du suivi. */
    seriesId: Int? = null,
): String {
    fun JSONObject.dest() = optJSONObject("destination")
    var state = api.getObject("api/import/state")
    val notes = mutableListOf<String>()
    val folders = state.optJSONArray("incompatible_folders").objects().filter { (it.int("pack_download_id") ?: -1) in trackingIds }
    for (f in folders) {
        try {
            api.postObject("api/import/incompatible-folder/convert-to-cbz", JSONObject().put("import_root", f.str("import_root") ?: "").put("relative_path", f.str("relative_path") ?: ""))
            notes += "${f.str("folder_name")} converti en CBZ"
        } catch (e: Exception) { notes += "${f.str("folder_name")} : conversion impossible (${e.readable()})" }
    }
    if (folders.isNotEmpty()) state = api.getObject("api/import/state")
    val files = state.optJSONArray("files").objects().filter { (it.dest()?.int("tracking_id") ?: -1) in trackingIds }
        .filter { onlyPath == null || it.str("filepath") == onlyPath }
    if (seriesId != null) files.forEach { f ->
        val d = f.dest() ?: return@forEach
        if (d.int("series_id") != seriesId) { d.put("series_id", seriesId).remove("volume_id"); f.put("manual_override", true) }
    }
    val ready = files.filter { it.dest()?.int("series_id") != null }
    // Tome choisi à la main (ex. intégrale sans numéro dans le nom) : écrit dans « parsed », comme la page /import du web.
    if (target != null) ready.forEach { f ->
        val n = target.number ?: JSONObject.NULL
        val p = f.optJSONObject("parsed") ?: JSONObject().also { f.put("parsed", it) }
        val special = target.kind == VolumeKind.Special
        // Spécial : rattaché par l'id du tome (target_volume_id), comme la page /import du web.
        p.put("volume", if (target.kind == VolumeKind.Tome) n else JSONObject.NULL)
            .put("is_integral", target.kind == VolumeKind.Integral).put("integral_number", if (target.kind == VolumeKind.Integral) n else JSONObject.NULL)
            .put("is_hs", target.kind == VolumeKind.Hs).put("hs_number", if (target.kind == VolumeKind.Hs) n else JSONObject.NULL)
            .put("is_episode", target.kind == VolumeKind.Episode).put("episode_number", if (target.kind == VolumeKind.Episode) n else JSONObject.NULL)
            .put("is_special", special).put("special_label", if (special) (target.label ?: JSONObject.NULL) else JSONObject.NULL)
            .put("target_volume_id", if (special) n else JSONObject.NULL).put("tracked_volume_conflict", JSONObject.NULL)
        f.put("manual_override", true)
    }
    val unassigned = files.size - ready.size
    if (unassigned > 0) notes += "$unassigned fichier(s) sans série assignée (utilisez « Assigner la série » d'abord)"
    if (ready.isEmpty()) {
        return (listOf("Rien à importer pour cette sélection.") + notes).joinToString("\n")
    }
    val res = api.postObject("api/import/execute", JSONObject().put("files", org.json.JSONArray(ready)))
    val parts = listOfNotNull(
        res.int("imported_count")?.takeIf { it > 0 }?.let { "$it importé(s)" },
        res.int("replaced_count")?.takeIf { it > 0 }?.let { "$it remplacé(s)" },
        res.int("skipped_count")?.takeIf { it > 0 }?.let { "$it ignoré(s)" },
        res.int("failed_count")?.takeIf { it > 0 }?.let { "$it en échec" },
    )
    val failures = res.optJSONArray("failures")?.let { a -> (0 until a.length()).map { a.opt(it).toString() } }.orEmpty()
    return (listOf(parts.joinToString(" · ").ifBlank { "Import terminé." }) + failures.take(3) + notes).joinToString("\n")
}


/** POST /api/import/rescan-file : revérifie un fichier refusé et efface son état d'échec, puis relance le scan. */
private suspend fun retryImportFile(api: io.github.gwenvador.bullarr.data.BullarrApi, filepath: String, rescan: () -> Unit): String {
    val r = api.postObject("api/import/rescan-file", JSONObject().put("filepath", filepath))
    rescan()
    return when {
        r.optBoolean("success") && r.optBoolean("valid") -> "Fichier lisible : il sera importé."
        r.optBoolean("success") -> "Toujours illisible : ${r.str("error") ?: "fichier incomplet"}. Le fichier n'est peut-être pas encore complet."
        else -> r.str("error") ?: "Nouvelle vérification impossible."
    }
}

/** Numéro de tome lu dans un nom de fichier : [T02], T02, Tome 2, « - 02 - ». */
internal fun tomeFromName(name: String): Int? = listOf(
    Regex("""\[T(\d{1,3})]""", RegexOption.IGNORE_CASE),
    Regex("""(?<![A-Za-z0-9])T(\d{1,3})(?![0-9])""", RegexOption.IGNORE_CASE),
    Regex("""Tome[ ._-]*(\d{1,3})""", RegexOption.IGNORE_CASE),
    Regex(""" - (\d{1,3}) - """),
).firstNotNullOfOrNull { it.find(name)?.groupValues?.get(1)?.toIntOrNull() }
