package io.github.gwenvador.bullarr.ui

import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.SolidColor
import io.github.gwenvador.bullarr.data.normalize
import io.github.gwenvador.bullarr.data.newsGuessSeriesTitle
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import io.github.gwenvador.bullarr.ui.Icon
import io.github.gwenvador.bullarr.ui.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.gwenvador.bullarr.data.str
import io.github.gwenvador.bullarr.data.bool
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.gwenvador.bullarr.data.DownloadJob
import io.github.gwenvador.bullarr.data.NewsItem
import io.github.gwenvador.bullarr.data.NewsType
import io.github.gwenvador.bullarr.data.formatBytes
import io.github.gwenvador.bullarr.data.parseEbdz
import io.github.gwenvador.bullarr.data.parseRss
import io.github.gwenvador.bullarr.data.parseTelegram
import io.github.gwenvador.bullarr.data.readable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import io.github.gwenvador.bullarr.data.SeriesSummary
import io.github.gwenvador.bullarr.data.parseLibraries
import io.github.gwenvador.bullarr.data.parseSeriesList
import io.github.gwenvador.bullarr.data.matchNewsItems
import io.github.gwenvador.bullarr.data.objects
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.outlined.Add
import androidx.compose.foundation.layout.width

// Onglet 0 = Tout ; les suivants suivent NewsType.
private val TABS = listOf("Tout") + NewsType.entries.map { it.label }

@Composable
fun NewsScreen(vm: AppViewModel, onOpenSeries: (Int, String) -> Unit) {
    val api = vm.api ?: return
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val feeds = vm.newsFeeds
    val errors = remember { mutableStateMapOf<NewsType, String>() }
    var loading by remember { mutableStateOf(false) }
    var rssRefreshing by remember { mutableStateOf(false) }
    var rssPass by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    // Entrée dont on choisit ou change la série (menu ⋮).
    var pickFor by remember { mutableStateOf<List<NewsItem>?>(null) }
    // Appui long sur l'en-tête d'un groupe : actions de tous ses albums.
    var groupMenu by remember { mutableStateOf<List<NewsItem>?>(null) }
    // Entrée dont on crée la série (dialogue d'ajout), puis rattachée à la nouvelle série.
    var addingFor by remember { mutableStateOf<List<NewsItem>?>(null) }

    // Mêmes réglages que la page web : premier lot des 100 entrées les plus récentes par source,
    // « Charger plus » récupère toute la fenêtre de 60 jours, puis « Charger une période plus
    // ancienne » ajoute 60 jours de plus (EBDZ et Telegram ; le RSS n'a pas d'historique).
    var loadingMore by remember { mutableStateOf(false) }

    // Origines des fiches Bédéthèque jointes par le serveur à chaque flux (champ racine « origins »,
    // même contenu que /api/bedetheque/origins) : genre et tags affichés dès la réponse.
    val inlineOrigins = vm.newsInlineOrigins
    fun keepOrigins(o: org.json.JSONObject) = o.also {
        it.optJSONObject("origins")?.let { m -> m.keys().forEach { k -> m.optJSONObject(k)?.let { e -> inlineOrigins[k] = e } } }
    }

    suspend fun fetchType(type: NewsType, refresh: Boolean, limit: Int? = NEWS_INITIAL_LIMIT, olderThanDays: Int? = null): List<NewsItem>? {
        errors.remove(type)
        val window = buildMap {
            put("days", vm.newsDaysWindow.toString())
            limit?.let { put("limit", it.toString()) }
            olderThanDays?.let { put("older_than_days", it.toString()) }
        }
        return try {
            val loaded = when (type) {
                NewsType.RSS -> {
                    if (olderThanDays != null) return null
                    val o = keepOrigins(api.getObject("api/ebdz/rss/latest", if (refresh) mapOf("limit" to "${limit ?: NEWS_INITIAL_LIMIT}", "refresh" to "1") else mapOf("limit" to "${limit ?: NEWS_INITIAL_LIMIT}")))
                    val (items, errs) = parseRss(o)
                    vm.newsRssNote = errs.takeIf { it.isNotEmpty() }?.joinToString("\n", prefix = "Flux RSS en erreur :\n")
                    rssRefreshing = o.bool("refreshing") == true
                    items
                }
                NewsType.TELEGRAM -> parseTelegram(keepOrigins(api.getObject("api/telegram-channels/latest", window)))
                NewsType.EBDZ -> keepOrigins(api.getObject("api/ebdz/latest", window)).let { o ->
                    vm.newsHasMoreEbdz = o.bool("has_more") == true
                    parseEbdz(o)
                }
            }
            if (olderThanDays == null) loaded
            else (feeds[type].orEmpty() + loaded).distinctBy { listOf(it.type, it.title, it.subtitle, it.date) }
        } catch (e: Exception) {
            errors[type] = e.readable()
            null
        }
    }

    suspend fun load(type: NewsType, refresh: Boolean, limit: Int? = NEWS_INITIAL_LIMIT, olderThanDays: Int? = null) {
        fetchType(type, refresh, limit, olderThanDays)?.let { feeds[type] = it }
    }

    suspend fun loadAll(refresh: Boolean) {
        loading = true
        if (refresh) {
            // Bouton Actualiser du site : relance aussi le scrape EBDZ et Telegram.
            kotlinx.coroutines.coroutineScope {
                listOf(
                    async { runCatching { api.postObject("api/ebdz/scrape", org.json.JSONObject()) } },
                    async { runCatching { api.postObject("api/telegram-channels/scrape", org.json.JSONObject()) } },
                ).awaitAll()
            }
            vm.newsDaysWindow = NEWS_DAYS
        }
        vm.newsFullWindow = false
        // Charge les 3 sources en parallèle puis applique en une fois pour éviter un affichage partiel/désordonné.
        val results = kotlinx.coroutines.coroutineScope {
            NewsType.entries.map { t -> async { t to fetchType(t, refresh) } }.awaitAll()
        }
        results.forEach { (t, list) -> if (list != null) feeds[t] = list }
        loading = false
        // Seule une actualisation demandée relit les flux ; le serveur calcule ensuite les séries.
        if (refresh) rssPass++
    }

    suspend fun loadMore() {
        loadingMore = true
        if (!vm.newsFullWindow) {
            val results = kotlinx.coroutines.coroutineScope {
                listOf(NewsType.EBDZ, NewsType.TELEGRAM).map { t -> async { t to fetchType(t, false, limit = null) } }.awaitAll()
            }
            results.forEach { (t, list) -> if (list != null) feeds[t] = list }
            vm.newsFullWindow = true
        } else {
            val older = vm.newsDaysWindow
            vm.newsDaysWindow += NEWS_DAYS
            val results = kotlinx.coroutines.coroutineScope {
                listOf(NewsType.EBDZ, NewsType.TELEGRAM).map { t -> async { t to fetchType(t, false, limit = null, olderThanDays = older) } }.awaitAll()
            }
            results.forEach { (t, list) -> if (list != null) feeds[t] = list }
        }
        loadingMore = false
    }
    // L'ouverture affiche ce que le serveur a en base (actualisé toutes les 15 min, séries déjà
    // calculées) sans rien redemander. Après « Actualiser » seulement, le serveur calcule les séries
    // des nouvelles releases : on relit alors le flux après 4, 8 puis 12 s pour les afficher.
    LaunchedEffect(rssPass) {
        if (rssPass == 0) return@LaunchedEffect
        var attempt = 1
        while (rssRefreshing && attempt <= 3) {
            kotlinx.coroutines.delay(4000L * attempt++)
            load(NewsType.RSS, refresh = false)
        }
    }
    LaunchedEffect(api) { if (feeds.isEmpty()) loadAll(refresh = false) }
    // Met à jour uniquement les entrées modifiées en mémoire (sans recharger tous les flux).
    fun updateMatchedInPlace(entries: List<NewsItem>, seriesId: Int?, title: String, bedethequeUrl: String?) {
        val targets = entries.toSet()
        val byType = entries.map { it.type }.toSet()
        byType.forEach { t ->
            val current = feeds[t] ?: return@forEach
            feeds[t] = current.map { item ->
                if (item !in targets) item
                else item.copy(
                    seriesId = seriesId,
                    seriesTitle = title.ifBlank { item.seriesTitle },
                    bedethequeUrl = bedethequeUrl?.takeIf { it.isNotBlank() } ?: if (seriesId == null) null else item.bedethequeUrl,
                    inLibrary = seriesId != null,
                    owned = if (seriesId == null) false else item.owned,
                )
            }
        }
    }
    // Un album, ou tous les albums d'un groupe (crayon de l'en-tête) : endpoint unique POST /api/nouveautes/match.
    suspend fun applySeries(entries: List<NewsItem>, seriesId: Int, fallbackTitle: String) {
        val res = matchNewsItems(api, entries, seriesId = seriesId)
        updateMatchedInPlace(entries, seriesId, res.str("title") ?: fallbackTitle, res.str("bedetheque_url"))
    }
    var nameOnlyFor by remember { mutableStateOf<List<NewsItem>?>(null) }
    var exclusionsPrefill by remember { mutableStateOf<String?>(null) }
    groupMenu?.let { members ->
        NewsGroupActions(
            vm, members,
            onDismiss = { groupMenu = null },
            onPickSeries = { pickFor = members },
            onOpenSeries = onOpenSeries,
            onExclude = { exclusionsPrefill = members.first().seriesTitle },
        )
    }
    exclusionsPrefill?.let { prefill ->
        NewsExclusionsSheet(
            vm = vm,
            initialPattern = prefill,
            onDismiss = { exclusionsPrefill = null },
            onAdded = { pat ->
                val norm = normalize(pat).replace(Regex("[^a-z0-9]+"), " ").trim()
                if (norm.isNotEmpty()) {
                    NewsType.entries.forEach { t ->
                        val cur = feeds[t] ?: return@forEach
                        feeds[t] = cur.filterNot { item ->
                            val hay = normalize(listOfNotNull(item.title, item.subtitle, item.seriesTitle, item.source).joinToString(" "))
                                .replace(Regex("[^a-z0-9]+"), " ").trim()
                            norm in hay
                        }
                    }
                }
            },
            onRemoved = { scope.launch { loadAll(refresh = false) } },
        )
    }
    fun attached(entries: List<NewsItem>) = if (entries.size > 1) " à ${entries.size} albums" else ""
    pickFor?.let { entries ->
        NewsSeriesPicker(vm, entries.first(), count = entries.size, onDismiss = { pickFor = null }, onNameOnly = {
            nameOnlyFor = entries
            pickFor = null
        }, onAddNew = {
            addingFor = entries
            pickFor = null
        }, onPick = { series ->
            pickFor = null
            launchAction(scope, context, "Série « ${series.title} » rattachée${attached(entries)}") {
                applySeries(entries, series.id, series.title)
            }
        })
    }
    nameOnlyFor?.let { entries ->
        val guessed = io.github.gwenvador.bullarr.data.newsGuessSeriesTitle(entries.first().rawHint).ifBlank { entries.first().seriesTitle }
        NewsNameOnlyDialog(vm, initialQuery = guessed, fullFilename = entries.first().rawHint, onDismiss = { nameOnlyFor = null }) { title, url ->
            nameOnlyFor = null
            launchAction(scope, context, "Nom « $title » associé${attached(entries)}") {
                val res = matchNewsItems(api, entries, title = title, bedethequeUrl = url)
                updateMatchedInPlace(entries, null, res.str("title") ?: title, res.str("bedetheque_url") ?: url)
            }
        }
    }
    addingFor?.let { entries ->
        SeriesAddDialog(vm, onDismiss = { addingFor = null }, initialQuery = entries.first().seriesTitle, onAdded = { sid, title ->
            addingFor = null
            launchAction(scope, context, "Série « $title » créée et rattachée${attached(entries)}", then = {
                vm.section = Section.Library; vm.openSeriesById(sid, title)
            }) {
                applySeries(entries, sid, title)
            }
        })
    }

    // Genre (BD / Comics / Manga) d'après l'origine de la fiche Bédéthèque, comme la page web :
    // POST /api/bedetheque/origins, par lots de 100, en redemandant tant que le serveur lit des pages.
    // Ce qui est déjà connu est gardé sur l'appareil (comme le localStorage du site) : affiché tout
    // de suite à l'ouverture, sans attendre le serveur ni relire Bédéthèque.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val originStore = remember { BdtOriginStore(ctx) }
    val genres = remember { mutableStateMapOf<String, String?>().also { m -> originStore.kinds.forEach { (u, k) -> m[u] = k } } }
    // Genre, années, tomes, parution : lus par le serveur dans la même fiche que l'origine.
    val metas = remember { mutableStateMapOf<String, List<String>>().also { m -> originStore.metas.forEach { (u, t) -> m[u] = t } } }
    var genreFilter by rememberSaveable { mutableStateOf<String?>(null) }
    // Possession : null = tout, true = possédés (ou déjà téléchargés), false = non possédés.
    var ownedFilter by rememberSaveable { mutableStateOf<Boolean?>(null) }
    // Pays masqués par défaut ; « Tous » les replie. La recherche filtre titre, sous-titre et série.
    var countriesOpen by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    // Ouvrir la recherche place le curseur dans le champ, sans second appui.
    LaunchedEffect(searchOpen) { if (searchOpen) searchFocus.requestFocus() }
    val wantedUrls = remember(feeds.toMap()) { feeds.values.flatten().mapNotNull { it.bedethequeUrl }.distinct() }
    LaunchedEffect(wantedUrls) {
        // Toutes les adresses sont demandées à chaque tour (par lots de 100) : un premier lot que le
        // serveur ne peut pas encore lire (limite Bédéthèque atteinte) ne bloque plus les suivants,
        // dont le serveur a souvent déjà la réponse en base.
        // Genre connu mais sans tags : redemandé aussi, le serveur a pu lire la fiche depuis.
        // Origines jointes au flux : appliquées tout de suite ; seules les adresses absentes (ou dont
        // les tags sont encore en lecture) sont demandées à /api/bedetheque/origins.
        wantedUrls.forEach { url ->
            val entry = inlineOrigins[url] ?: return@forEach
            genres[url] = entry.str("kind")
            bdtMetaTags(entry.optJSONObject("meta")).takeIf { it.isNotEmpty() }?.let { metas[url] = it }
        }
        if (wantedUrls.any { it in inlineOrigins }) originStore.save(genres, metas)
        var missing = wantedUrls.filter { url ->
            val inline = inlineOrigins[url]
            if (inline != null) inline.optBoolean("meta_pending") && url !in metas else url !in genres || url !in metas
        }
        // Fiches dont le serveur n'a pas encore lu les tags (meta_pending) : redemandées aux tours suivants.
        val metaPending = HashSet<String>()
        var rounds = 0
        while (missing.isNotEmpty() && rounds++ < 20) {
            var progress = false
            var pending = false
            var limited = false
            for (batch in missing.chunked(100)) {
                val o = runCatching {
                    api.postObject("api/bedetheque/origins", org.json.JSONObject().put("urls", org.json.JSONArray(batch)))
                }.getOrNull() ?: return@LaunchedEffect
                val answered = o.optJSONObject("origins")
                answered?.keys()?.forEach { url ->
                    val entry = answered.optJSONObject(url)
                    genres[url] = entry?.str("kind")
                    bdtMetaTags(entry?.optJSONObject("meta")).takeIf { it.isNotEmpty() }?.let { metas[url] = it }
                    if (entry?.optBoolean("meta_pending") == true && url !in metas) metaPending += url else metaPending -= url
                    progress = true
                }
                if (o.optInt("pending") > 0) pending = true
                else if (answered == null || answered.length() == 0) batch.forEach { genres[it] = null }
                if (o.optBoolean("limited")) limited = true
            }
            originStore.save(genres, metas)
            missing = wantedUrls.filter { it !in genres || it in metaPending }
            // Plus rien à lire, ou Bédéthèque en pause / limite atteinte sans aucun progrès : on s'arrête.
            if (!pending || (limited && !progress)) break
            kotlinx.coroutines.delay(if (progress) 300 else 5_000)
        }
    }

    val shownTypes = if (tab == 0) NewsType.entries else listOf(NewsType.entries[tab - 1])
    val items = remember(tab, feeds.toMap(), genreFilter, ownedFilter, genres.toMap(), query) {
        val q = normalize(query).trim()
        shownTypes.flatMap { feeds[it].orEmpty() }
            .filter { genreFilter == null || it.bedethequeUrl?.let { u -> genres[u] } == genreFilter }
            .filter { ownedFilter == null || newsIsOwned(it) == ownedFilter }
            .filter { q.isEmpty() || normalize(listOfNotNull(it.title, it.subtitle, it.seriesTitle).joinToString(" ")).contains(q) }
            .sortedByDescending { it.date ?: "" }
    }

    // « si les mêmes albums apparaissent dans les 2 dernières heures, concatène-les » : comme le site.
    val groups = remember(items) { groupConsecutiveSeries(gatherRecentSeries(items)) }
    val expandedGroups = remember { mutableStateMapOf<String, Boolean>() }

    Column(Modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            TABS.forEachIndexed { i, t ->
                val count = if (i == 0) NewsType.entries.sumOf { feeds[it]?.size ?: 0 } else feeds[NewsType.entries[i - 1]]?.size
                Tab(selected = tab == i, onClick = { tab = i }, text = {
                    // Logo de la source (Tout garde son mot), suivi du nombre d'entrées.
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (i == 0) Text(t) else Logo(NewsType.entries[i - 1].name.lowercase(), t, 22.dp, tip = false)
                        if (count != null && count > 0) Text("$count")
                    }
                })
            }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (countriesOpen && !searchOpen) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(null to "Genre", "bd" to "BD", "comics" to "Comics", "manga" to "Manga").forEach { (k, l) ->
                        // Drapeau du genre (BD = France, Comics = USA, Manga = Japon), nombre d'entrées à côté.
                        val n = if (k == null) null else feeds.values.flatten().count { it.bedethequeUrl?.let { u -> genres[u] } == k }
                        FilterChip(selected = genreFilter == k, onClick = { genreFilter = k; if (k == null) countriesOpen = false }, label = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (k == null) Text(l) else Logo(k, l, 20.dp, tip = false)
                                if (n != null && n > 0) Text("$n")
                            }
                        })
                    }
                }
            } else {
                // Pendant une recherche, un appui sur « Genre » ferme la recherche.
                FilterChip(selected = genreFilter != null, onClick = { if (searchOpen) { searchOpen = false; query = "" } else countriesOpen = true }, label = {
                    if (genreFilter == null) Text("Genre") else Logo(genreFilter, genreFilter.orEmpty(), 20.dp, tip = false)
                })
                // Possession : un appui passe de Tout à Possédés, puis Non possédés, puis Tout.
                if (!searchOpen) FilterChip(selected = ownedFilter != null, onClick = {
                    ownedFilter = when (ownedFilter) { null -> true; true -> false; false -> null }
                }, label = { Text(when (ownedFilter) { null -> "Possession"; true -> "Possédés"; false -> "Non possédés" }) })
                if (searchOpen) BasicTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    // Même hauteur que les chips (32 dp) : le champ Material fait 56 dp de haut minimum.
                    decorationBox = { inner ->
                        Box(
                            Modifier.fillMaxWidth().height(32.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (query.isEmpty()) Text("Titre ou série", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            inner()
                        }
                    },
                    modifier = Modifier.weight(1f).focusRequester(searchFocus),
                )
                else Spacer(Modifier.weight(1f))
            }
            // Mots-clés masqués / censurés dans Nouveautés (serveur + app).
            IconButton(onClick = { exclusionsPrefill = "" }) {
                Icon(Icons.Outlined.Block, contentDescription = "Entrées masquées", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Actualiser : relit les flux RSS et relance les scrapes EBDZ / Telegram (comme le bouton du site).
            IconButton(onClick = { if (!loading) scope.launch { loadAll(refresh = true) } }) {
                if (loading && feeds.isNotEmpty()) androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Outlined.Refresh, contentDescription = "Actualiser les nouveautés", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) query = "" }) {
                Icon(
                    Icons.Outlined.Search, contentDescription = "Rechercher dans les nouveautés",
                    tint = if (searchOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (loading && feeds.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
        PullToRefreshBox(
            isRefreshing = loading && feeds.isNotEmpty(),
            onRefresh = { scope.launch { loadAll(refresh = true) } },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                shownTypes.forEach { t ->
                    errors[t]?.let { msg -> item(key = "err-$t") { ErrorCard("${t.label} : $msg", Modifier.padding(16.dp), onRetry = { scope.launch { load(t, false) } }) } }
                }
                if (NewsType.RSS in shownTypes) vm.newsRssNote?.let { item(key = "rss-note") { ErrorCard(it, Modifier.padding(16.dp)) } }
                if (!loading && items.isEmpty() && shownTypes.none { errors[it] != null }) {
                    item { EmptyState("Rien de neuf", "Aucune entrée récente.") }
                }
                // Albums consécutifs d'une même série : une seule ligne « série », dépliable (comme le site).
                groups.forEachIndexed { gi, members ->
                    val first = members.first()
                    val genreOf = { it: NewsItem -> it.bedethequeUrl?.let { u -> genres[u] } }
                    val tagsOf = { it: NewsItem -> it.bedethequeUrl?.let { u -> metas[u] }.orEmpty() }
                    if (members.size == 1) item(key = "${first.type}-$gi-${first.title.hashCode()}") {
                        NewsRow(vm, first, showType = tab == 0, genre = genreOf(first), onActions = { groupMenu = listOf(it) }, bdtTags = tagsOf(first))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    } else {
                        val groupId = "${newsGroupKey(first)}|${first.date}"
                        val open = expandedGroups[groupId] == true
                        item(key = "g-$gi-$groupId") {
                            NewsGroupRow(first, members.size, ownedCount = members.count(::newsIsOwned), showType = tab == 0, genre = genreOf(first), bdtTags = tagsOf(first), expanded = open, onPickSeries = { groupMenu = members }) {
                                if (open) expandedGroups.remove(groupId) else expandedGroups[groupId] = true
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        if (open) members.forEachIndexed { mi, m ->
                            item(key = "g-$gi-$groupId-$mi") {
                                // Date, type et origine laissés vides quand ils répètent ceux de la ligne série.
                                NewsRow(
                                    vm, m, showType = tab == 0 && m.type != first.type,
                                    genre = genreOf(m).takeIf { it != genreOf(first) },
                                    onActions = { groupMenu = listOf(it) },
                                    hideDate = m.date == first.date, nested = true,
                                )
                                HorizontalDivider(Modifier.padding(start = 28.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                }
                val moreAvailable = !vm.newsFullWindow || (vm.newsHasMoreEbdz && shownTypes != listOf(NewsType.RSS))
                if (feeds.isNotEmpty() && !loading && moreAvailable && shownTypes != listOf(NewsType.RSS)) item(key = "load-more") {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        if (loadingMore) androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp))
                        else androidx.compose.material3.OutlinedButton(onClick = { scope.launch { loadMore() } }) {
                            Text(if (!vm.newsFullWindow) "Charger plus" else "Charger une période plus ancienne")
                        }
                    }
                }
            }
        }
    }
}

/** Choix ou changement de la série d'une entrée : toutes les bibliothèques, recherche par titre. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewsSeriesPicker(vm: AppViewModel, item: NewsItem, count: Int = 1, onPick: (SeriesSummary) -> Unit, onNameOnly: () -> Unit, onAddNew: () -> Unit, onDismiss: () -> Unit) {
    val api = vm.api
    var all by remember { mutableStateOf<List<SeriesSummary>?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(api) {
        if (api == null) return@LaunchedEffect
        try {
            val libs = parseLibraries(api.getArray("api/libraries"))
            all = libs.flatMap { lib -> parseSeriesList(api.getArray("api/library/${lib.id}/series")) }.sortedBy { it.title.lowercase() }
        } catch (e: Exception) {
            failed = e.readable()
        }
    }
    val terms = normalize(query).split(' ').filter { it.isNotBlank() }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (count > 1) {
                Text(item.seriesTitle, style = MaterialTheme.typography.titleMedium)
                Text(item.rawHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("La série choisie s'applique aux $count albums du groupe.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Text(item.rawHint, style = MaterialTheme.typography.titleMedium)
            item.seriesId?.let {
                Text("Rattachée actuellement à : ${item.seriesTitle}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it }, label = { Text("Chercher une série") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            failed?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            val list = all
            if (list == null && failed == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick = onNameOnly, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Associer un nom / Bédéthèque (sans créer)")
            }
            TextButton(onClick = onAddNew, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Créer une nouvelle série")
            }
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                items(list.orEmpty().filter { s -> terms.isEmpty() || terms.all { it in s.searchKey } }.take(200), key = { it.id }) { s ->
                    ListItem(
                        headlineContent = { Text(s.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { s.author?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                        trailingContent = { if (s.id == item.seriesId) Icon(Icons.Outlined.Check, contentDescription = "Série actuelle") },
                        modifier = Modifier.clickable { onPick(s) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewsNameOnlyDialog(
    vm: AppViewModel,
    initialQuery: String,
    fullFilename: String = "",
    onDismiss: () -> Unit,
    onConfirm: (title: String, bedethequeUrl: String) -> Unit,
) {
    val api = vm.api ?: return
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(initialQuery) }
    var pickedUrl by rememberSaveable { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<org.json.JSONObject>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Associer un nom (sans créer la série)", style = MaterialTheme.typography.titleMedium)
            if (fullFilename.isNotBlank()) {
                Text(fullFilename, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; pickedUrl = "" },
                label = { Text("Nom de la série") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    enabled = name.isNotBlank() && !searching,
                    onClick = {
                        searching = true; error = null
                        scope.launch {
                            try {
                                val res = api.getObject("api/bedetheque/search", mapOf("q" to name.trim()))
                                results = res.optJSONArray("results").objects()
                                if (results.isEmpty()) error = "Aucune fiche Bédéthèque trouvée"
                            } catch (e: Exception) {
                                error = e.readable()
                            } finally {
                                searching = false
                            }
                        }
                    },
                ) { Text(if (searching) "Recherche…" else "Chercher sur Bédéthèque") }
                Spacer(Modifier.weight(1f))
                androidx.compose.material3.Button(enabled = name.isNotBlank(), onClick = { onConfirm(name.trim(), pickedUrl) }) {
                    Text("Valider")
                }
            }
            if (pickedUrl.isNotBlank()) {
                Text("Fiche Bédéthèque sélectionnée", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(results.take(40)) { r ->
                    val rTitle = r.str("title") ?: ""
                    val rUrl = r.str("url") ?: ""
                    ListItem(
                        headlineContent = { Text(rTitle, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { r.str("origin")?.let { Text(it, maxLines = 1) } },
                        trailingContent = { if (pickedUrl == rUrl && rUrl.isNotBlank()) Icon(Icons.Outlined.Check, contentDescription = null) },
                        modifier = Modifier.clickable {
                            name = rTitle
                            pickedUrl = rUrl
                        },
                    )
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun NewsRow(
    vm: AppViewModel, item: NewsItem, showType: Boolean, genre: String?, onActions: (NewsItem) -> Unit,
    hideDate: Boolean = false, nested: Boolean = false, bdtTags: List<String> = emptyList(),
) {
    val cs = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current
    val dl = vm.downloads
    val sentTo = item.files.firstNotNullOfOrNull { dl.sent[it.job.key] }

    Row(
        // Appui : ouvre la source ; appui long : actions de l'album (même fenêtre qu'un groupe).
        // Album déjà possédé : atténué (comme sur le site), il reste lisible et utilisable.
        Modifier.fillMaxWidth().alpha(if (item.owned) 0.45f else 1f).combinedClickable(
            onClick = { item.link?.let { runCatching { uri.openUri(it) } } },
            onLongClick = { onActions(item) }, onLongClickLabel = "Actions de l'album",
        )
            .padding(start = if (nested) 28.dp else 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Présentation : 1) série + drapeau d'origine, 2) nom du fichier, 3) une seule ligne
        // « source · heure · taille » suivie des états (possédé, envoyé…). Bédéthèque et les
        // autres liens sont dans le menu ⋮, plus de rangée d'icônes à déchiffrer.
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // Dans un groupe déplié, la série est déjà sur la ligne au-dessus : le fichier passe en titre.
                Text(if (nested) item.title else item.subtitle ?: item.title,
                    style = if (nested) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleSmall,
                    fontWeight = if (nested) FontWeight.Medium else FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                GenreFlag(genre)
            }
            // Tags Bédéthèque sous le nom de la série (pas sur les albums d'un groupe déplié).
            if (!nested) BdtTags(bdtTags)
            if (item.subtitle != null && !nested) Text(item.title, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            androidx.compose.foundation.layout.FlowRow(
                Modifier.padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                SourceLine(item, showType, hideDate)
                if (item.owned) Tag("Possédé", cs.primaryContainer, cs.onPrimaryContainer)
                // Fichier Telegram / RSS déjà téléchargé (le site affiche « Déjà téléchargé »).
                else if (item.downloaded) Tag("Téléchargé", cs.primaryContainer, cs.onPrimaryContainer)
                else if (item.inLibrary) Tag("Série suivie", cs.secondaryContainer, cs.onSecondaryContainer)
                if (sentTo != null) Tag("Envoyé · $sentTo", cs.secondaryContainer, cs.onSecondaryContainer)
            }
        }
        // Par défaut l'éclair : ajoute la série si besoin et télécharge le fichier (comme « Ajouter la série et
        // télécharger » du menu). Album déjà possédé : le bouton reste « Télécharger » pour choisir et remplacer.
        if (item.files.isNotEmpty() && !item.owned) {
            IconButton(onClick = { dl.quick = item }) {
                Icon(Icons.Outlined.Bolt, contentDescription = if (item.seriesId == null) "Ajouter la série et télécharger" else "Télécharger dans la série")
            }
        } else if (item.files.isNotEmpty()) {
            IconButton(onClick = {
                dl.choose(item.subtitle ?: item.title, item.files.map { f ->
                    f.job to listOfNotNull(f.volumeLabel, if (f.owned) "Possédé : sera remplacé" else null).joinToString(" · ").ifBlank { null }
                })
            }) { Icon(Icons.Outlined.Download, contentDescription = "Télécharger") }
        }
    }
}

/** Fenêtre des nouveautés EBDZ et Telegram, en jours, et pas de « période plus ancienne » : comme le site (nouveautesDaysWindow, NOUVEAUTES_WINDOW_STEP). */
private const val NEWS_DAYS = 60

/** Premier lot affiché par source, comme le site (NOUVEAUTES_INITIAL_LIMIT). */
private const val NEWS_INITIAL_LIMIT = 100


/**
 * Clé de série d'une entrée (comme _nouveautesSeriesGroupKey du site) : série locale
 * (matched_series_id pour EBDZ, series_id sinon), sinon fiche Bédéthèque, sinon titre de
 * série normalisé ; null si rien ne permet de regrouper.
 */
internal fun newsGroupKey(item: NewsItem): String? {
    item.seriesId?.let { return "s:$it" }
    item.bedethequeUrl?.takeIf { it.isNotBlank() }?.let { return "b:$it" }
    val r = item.raw
    fun str(k: String) = r.optString(k, "").takeIf { it.isNotBlank() && it != "null" }
    // VK sans série reconnue : les fichiers d'un même sujet vont ensemble.
    str("vk_topic")?.let { return "vk:" + normalize(it).trim() }
    // Release RSS sans série : nom deviné avant le numéro de tome (« … T05 », « ….T06 »).
    val title = if (item.type == NewsType.EBDZ) str("matched_series_title") ?: str("bedetheque_title") ?: newsGuessSeriesTitle(str("title")).ifEmpty { null } ?: str("title")
    else str("series_title") ?: str("bedetheque_title") ?: str("parsed_title") ?: newsGuessSeriesTitle(str("title") ?: str("filename")).ifEmpty { null }
    return title?.let { normalize(it).trim() }?.takeIf { it.isNotEmpty() }?.let { "t:$it" }
}

/**
 * Clés d'une entrée pour le regroupement : sa clé de série, plus ses noms compactés (sans
 * espaces, ponctuation ni parenthèses) pour qu'un album rattaché à sa fiche (« Dragon Ball
 * (Perfect Edition) ») rejoigne les releases voisines au nom seulement deviné (« Dragonball
 * Perfect Edition T05 »).
 */
internal fun newsGroupKeys(item: NewsItem): Set<String> {
    val r = item.raw
    fun str(k: String) = r.optString(k, "").takeIf { it.isNotBlank() && it != "null" }
    val names = listOfNotNull(
        item.seriesTitle,
        newsGuessSeriesTitle(str("title") ?: str("filename") ?: item.title).ifEmpty { null },
    )
    return buildSet {
        newsGroupKey(item)?.let { add(it) }
        names.map { compactSeriesName(it) }.filter { it.length >= 4 }.forEach { add("n:$it") }
    }
}

internal fun compactSeriesName(name: String): String = normalize(name).filter { it.isLetterOrDigit() }

/** Date d'une entrée en minutes (« 2026-11-13 07:20 » ou « 2026-11-13T07:20 ») ; null sans heure. */
internal fun newsMinutes(date: String?): Long? {
    val d = date?.trim()?.replace('T', ' ')?.take(16) ?: return null
    return runCatching {
        java.time.LocalDateTime.parse(d, java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            .toEpochSecond(java.time.ZoneOffset.UTC) / 60
    }.getOrNull()
}

private const val GATHER_WINDOW_MINUTES = 120L

/**
 * Liste triée par date : chaque album entraîne juste derrière lui les albums suivants de la même
 * série publiés à moins de 2 h du dernier album rapproché, même entrecoupés d'autres séries ; l'ordre relatif du reste
 * ne change pas. Une date manquante ne rapproche rien.
 */
internal fun gatherRecentSeries(items: List<NewsItem>): List<NewsItem> {
    val times = items.map { newsMinutes(it.date) }
    val keys = items.map { newsGroupKeys(it) }
    val used = BooleanArray(items.size)
    val out = ArrayList<NewsItem>(items.size)
    for (i in items.indices) {
        if (used[i]) continue
        used[i] = true
        out.add(items[i])
        var t = times[i] ?: continue
        if (keys[i].isEmpty()) continue
        val groupKeys = keys[i].toMutableSet()
        for (j in i + 1 until items.size) {
            val tj = times[j] ?: break
            // Fenêtre glissante : mesurée depuis le dernier album rapproché (T9 20:03, T8 19:01,
            // T7 18:40, T6 17:20 vont ensemble), pas seulement depuis le premier.
            if (kotlin.math.abs(t - tj) > GATHER_WINDOW_MINUTES) break
            if (!used[j] && keys[j].any { it in groupKeys }) { used[j] = true; out.add(items[j]); groupKeys.addAll(keys[j]); t = tj }
        }
    }
    return out
}

/** Regroupe les entrées CONSÉCUTIVES d'une même série ; un album d'une autre série coupe le groupe. */
internal fun groupConsecutiveSeries(items: List<NewsItem>): List<List<NewsItem>> {
    val out = mutableListOf<MutableList<NewsItem>>()
    var groupKeys: MutableSet<String> = mutableSetOf()
    for (it in items) {
        val keys = newsGroupKeys(it)
        if (out.isNotEmpty() && keys.any { k -> k in groupKeys }) {
            out.last().add(it); groupKeys.addAll(keys)
        } else {
            out.add(mutableListOf(it)); groupKeys = keys.toMutableSet()
        }
    }
    return out
}

/** Ligne « série » d'un groupe replié : nom, nombre d'albums, date / type / origine du plus récent. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun NewsGroupRow(first: NewsItem, count: Int, ownedCount: Int, showType: Boolean, genre: String?, bdtTags: List<String>, expanded: Boolean, onPickSeries: () -> Unit, onToggle: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        // Appui : déplier ; appui long : actions du groupe (tout importer, série, fiche…).
        // Tous les albums du groupe possédés : groupe atténué.
        Modifier.fillMaxWidth().alpha(if (count > 0 && ownedCount == count) 0.45f else 1f).combinedClickable(onClick = onToggle, onLongClick = onPickSeries, onLongClickLabel = "Actions des $count albums")
            .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(first.seriesTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                GenreFlag(genre)
            }
            BdtTags(bdtTags)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tag("$count albums", cs.secondaryContainer, cs.onSecondaryContainer)
                // Possession visible sans déplier le groupe.
                if (ownedCount == count) Tag("✓ Possédés", cs.primaryContainer, cs.onPrimaryContainer)
                else if (ownedCount > 0) Tag("✓ $ownedCount/$count possédés", cs.primaryContainer, cs.onPrimaryContainer)
                SourceLine(first, showType, hideDate = false, withSize = false)
            }
        }
        Icon(
            if (expanded) androidx.compose.material.icons.Icons.Outlined.ExpandLess else androidx.compose.material.icons.Icons.Outlined.ExpandMore,
            contentDescription = if (expanded) "Replier" else "Déplier les albums", tint = cs.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}


/** Album possédé, ou fichier Telegram / RSS déjà téléchargé. */
internal fun newsIsOwned(item: NewsItem): Boolean = item.owned || item.downloaded

/** « genre:Aventure », « 2019–2024 », « 5 tomes », « Série en cours » depuis le « meta » de /api/bedetheque/origins. */
internal fun bdtMetaTags(meta: org.json.JSONObject?): List<String> {
    if (meta == null) return emptyList()
    val genres = meta.optString("genre").split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "null" }.map { "genre:$it" }
    val start = meta.optInt("year_start", 0); val end = meta.optInt("year_end", 0)
    val years = when { start == 0 -> null; end != 0 && end != start -> "$start–$end"; else -> "$start" }
    val tomes = meta.optInt("total_volumes", 0).takeIf { it > 0 }?.let { "$it tome${if (it > 1) "s" else ""}" }
    val status = meta.optString("status").takeIf { it.isNotBlank() && it != "null" }
    return genres + listOfNotNull(years, tomes, status)
}

/** Tags Bédéthèque : genres en couleur, puis années, tomes et parution. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun BdtTags(tags: List<String>) {
    if (tags.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    androidx.compose.foundation.layout.FlowRow(
        Modifier.padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tags.forEach { t ->
            if (t.startsWith("genre:")) Tag(t.removePrefix("genre:"), cs.tertiaryContainer, cs.onTertiaryContainer)
            else Tag(t, cs.surfaceVariant, cs.onSurfaceVariant)
        }
    }
}

/** Drapeau d'origine (BD = France, Comics = USA, Manga = Japon), discret, à côté du titre. */
@Composable
private fun GenreFlag(genre: String?) {
    when (genre) {
        "bd" -> Logo("bd", "BD", 14.dp)
        "comics" -> Logo("comics", "Comics", 14.dp)
        "manga" -> Logo("manga", "Manga", 14.dp)
    }
}

/** « [logo] C411 · 14:21 · 37 Mo » : un seul logo (celui de la source, sinon le type RSS / Telegram / EBDZ). */
@Composable
private fun SourceLine(item: NewsItem, showType: Boolean, hideDate: Boolean, withSize: Boolean = true) {
    val cs = MaterialTheme.colorScheme
    val source = item.source?.replace("Prowlarr · ", "")?.replace("Prowlarr — ", "")
    val srcKey = logoKey(item.source)?.takeIf { hasLogo(it) }
    val text = listOfNotNull(source ?: item.type.label, item.date?.takeUnless { hideDate }?.let { shortNewsDate(it) },
        if (withSize) formatBytes(item.sizeBytes) else null).joinToString(" · ")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        when {
            srcKey != null -> Logo(srcKey, source ?: "", 14.dp)
            showType || source == null -> Logo(item.type.name.lowercase(), item.type.label, 14.dp)
        }
        Text(text, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** « 2026-11-09 14:21 » → « 14:21 » aujourd'hui, « hier 14:21 », sinon « 7 nov. 14:21 ». */
internal fun shortNewsDate(d: String): String {
    val date = runCatching { java.time.LocalDate.parse(d.take(10)) }.getOrNull() ?: return d
    val time = d.drop(11).take(5)
    val today = java.time.LocalDate.now()
    val day = when (date) {
        today -> null
        today.minusDays(1) -> "hier"
        else -> date.format(java.time.format.DateTimeFormatter.ofPattern(if (date.year == today.year) "d MMM" else "d MMM yyyy", java.util.Locale.FRENCH))
    }
    return listOfNotNull(day, time.ifBlank { null }).joinToString(" ")
}

/** Actions d'un groupe d'albums (appui long sur son en-tête), comme l'en-tête de groupe du site. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewsGroupActions(vm: AppViewModel, members: List<NewsItem>, onDismiss: () -> Unit, onPickSeries: () -> Unit, onOpenSeries: (Int, String) -> Unit, onExclude: () -> Unit = {}) {
    val uri = LocalUriHandler.current
    val dl = vm.downloads
    val first = members.first()
    val seriesId = members.firstNotNullOfOrNull { it.seriesId }
    val bd = members.firstNotNullOfOrNull { it.bedethequeUrl?.takeIf { u -> u.isNotBlank() } }
    val withFiles = members.filter { it.files.isNotEmpty() }
    val single = members.singleOrNull()
    val clipboard = LocalClipboardManager.current
    val copyable = single?.files?.firstOrNull()?.job?.let { j ->
        when (j) { is DownloadJob.Ed2k -> j.link; is DownloadJob.Torrent -> j.url; is DownloadJob.Vk -> j.url; else -> null }
    }
    @Composable
    fun Entry(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, detail: String? = null, enabled: Boolean = true, action: () -> Unit) {
        val cs = MaterialTheme.colorScheme
        // Grisée : l'action reste visible, la raison est écrite en dessous.
        ListItem(
            headlineContent = { Text(label, color = if (enabled) androidx.compose.ui.graphics.Color.Unspecified else cs.onSurface.copy(alpha = 0.38f)) },
            supportingContent = detail?.let { { Text(it, style = MaterialTheme.typography.bodySmall, color = if (enabled) cs.onSurfaceVariant else cs.onSurfaceVariant.copy(alpha = 0.7f)) } },
            leadingContent = { Icon(icon, contentDescription = null, tint = if (enabled) cs.onSurfaceVariant else cs.onSurfaceVariant.copy(alpha = 0.38f)) },
            modifier = Modifier.clickable(enabled = enabled) { onDismiss(); action() },
        )
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text(first.seriesTitle, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
            Text(single?.title ?: "${members.size} albums", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp))
            // Éclair de l'en-tête du site : ajoute la série si besoin et télécharge ses tomes manquants.
            val missing = withFiles.filter { !it.owned }
            val why = when {
                missing.isNotEmpty() -> null
                withFiles.isEmpty() -> "Aucun fichier téléchargeable dans ces albums : seulement un lien vers la source"
                else -> "Tous les albums du groupe sont déjà possédés (« Choisir les fichiers » permet de les remplacer)"
            }
            if (single != null) Entry(Icons.Outlined.Bolt, if (seriesId == null) "Ajouter la série et télécharger" else "Télécharger dans la série",
                why?.replace("Tous les albums du groupe sont déjà possédés", "Album déjà possédé")?.replace("ces albums", "cet album"),
                enabled = why == null) { dl.quick = single }
            else Entry(Icons.Outlined.Bolt, if (seriesId == null) "Ajouter la série et tout importer" else "Tout importer",
                why ?: "${missing.size} album(s) non possédé(s) envoyé(s) au téléchargement", enabled = why == null) { dl.quickAll = missing }
            if (withFiles.isNotEmpty()) Entry(Icons.Outlined.Download, if (single != null) "Télécharger" else "Choisir les fichiers à télécharger") {
                dl.choose(single?.let { it.subtitle ?: it.title } ?: first.seriesTitle, withFiles.flatMap { m ->
                    m.files.map { f -> f.job to listOfNotNull(f.volumeLabel ?: m.title, if (f.owned) "Possédé : sera remplacé" else null).joinToString(" · ").ifBlank { null } }
                })
            }
            Entry(Icons.Outlined.Edit, if (seriesId == null) "Choisir la série" else "Changer la série", if (members.size > 1) "S'applique aux ${members.size} albums" else null, action = onPickSeries)
            seriesId?.let { id -> Entry(Icons.Outlined.CollectionsBookmark, "Ouvrir la série") { onOpenSeries(id, first.seriesTitle) } }
            bd?.let { url -> Entry(Icons.AutoMirrored.Outlined.OpenInNew, "Fiche Bédéthèque") { runCatching { uri.openUri(url) } } }
            single?.link?.let { link -> Entry(Icons.AutoMirrored.Outlined.OpenInNew, "Ouvrir la source") { runCatching { uri.openUri(link) } } }
            copyable?.let { link -> Entry(Icons.Outlined.ContentCopy, "Copier le lien") { clipboard.setText(AnnotatedString(link)) } }
            Entry(Icons.Outlined.Search, "Chercher ailleurs") {
                vm.search.context = null
                vm.search.title = first.seriesTitle
                vm.search.volume = ""
                vm.search.search()
                vm.goToSearch()
            }
            Entry(Icons.Outlined.Block, "Masquer de Nouveautés", "Filtre les entrées contenant ce nom") { onExclude() }
        }
    }
}

/** Gestion des mots-clés masqués dans Nouveautés (GET/POST/DELETE /api/nouveautes/exclusions). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewsExclusionsSheet(
    vm: AppViewModel,
    initialPattern: String,
    onDismiss: () -> Unit,
    onAdded: (String) -> Unit,
    onRemoved: () -> Unit,
) {
    val api = vm.api ?: return
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf(initialPattern) }
    var list by remember { mutableStateOf<List<Pair<Int, String>>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun parseExcl(o: org.json.JSONObject): List<Pair<Int, String>> =
        o.optJSONArray("exclusions").objects().mapNotNull { e ->
            val id = e.optInt("id", -1).takeIf { it > 0 } ?: return@mapNotNull null
            val pat = e.str("pattern") ?: return@mapNotNull null
            id to pat
        }

    LaunchedEffect(api) {
        loading = true; error = null
        try { list = parseExcl(api.getObject("api/nouveautes/exclusions")) }
        catch (e: Exception) { error = e.readable() }
        finally { loading = false }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Entrées masquées (Nouveautés)", style = MaterialTheme.typography.titleMedium)
            Text(
                "Toute entrée contenant un de ces mots-clés (sans tenir compte des accents ni de la casse) est masquée sur le web et l'app.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input, onValueChange = { input = it },
                    label = { Text("Ex. journaux quebec") },
                    singleLine = true, modifier = Modifier.weight(1f),
                )
                androidx.compose.material3.Button(
                    enabled = input.isNotBlank() && !busy,
                    onClick = {
                        val pat = input.trim()
                        busy = true; error = null
                        scope.launch {
                            try {
                                list = parseExcl(api.postObject("api/nouveautes/exclusions", org.json.JSONObject().put("pattern", pat)))
                                input = ""
                                onAdded(pat)
                            } catch (e: Exception) {
                                error = e.readable()
                            } finally { busy = false }
                        }
                    },
                ) { Text("Masquer") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (list.isEmpty()) Text("Aucun mot-clé masqué.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else LazyColumn(Modifier.heightIn(max = 280.dp)) {
                items(list, key = { it.first }) { (id, pat) ->
                    ListItem(
                        headlineContent = { Text(pat, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        trailingContent = {
                            IconButton(enabled = !busy, onClick = {
                                busy = true; error = null
                                scope.launch {
                                    try {
                                        list = parseExcl(api.deleteObject("api/nouveautes/exclusions/$id"))
                                        onRemoved()
                                    } catch (e: Exception) {
                                        error = e.readable()
                                    } finally { busy = false }
                                }
                            }) { Icon(Icons.Outlined.Close, contentDescription = "Retirer") }
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

/** Genres et tags Bédéthèque déjà reçus du serveur, gardés sur l'appareil (ils ne changent pas). */
private class BdtOriginStore(context: android.content.Context) {
    private val prefs = context.getSharedPreferences("bdt_origins", android.content.Context.MODE_PRIVATE)
    val kinds = mutableMapOf<String, String>()
    val metas = mutableMapOf<String, List<String>>()

    init {
        runCatching {
            val o = org.json.JSONObject(prefs.getString("v1", null) ?: "{}")
            o.keys().forEach { url ->
                val e = o.optJSONObject(url) ?: return@forEach
                e.optString("k").takeIf { it.isNotEmpty() }?.let { kinds[url] = it }
                e.optJSONArray("t")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() } }
                    ?.takeIf { it.isNotEmpty() }?.let { metas[url] = it }
            }
        }
    }

    /** Seules les réponses utiles sont gardées : une fiche sans origine ni tag sera redemandée. */
    fun save(genres: Map<String, String?>, tags: Map<String, List<String>>) {
        val o = org.json.JSONObject()
        (genres.keys + tags.keys).forEach { url ->
            val k = genres[url]; val t = tags[url]
            if (k == null && t.isNullOrEmpty()) return@forEach
            o.put(url, org.json.JSONObject().apply {
                k?.let { put("k", it) }
                t?.takeIf { it.isNotEmpty() }?.let { put("t", org.json.JSONArray(it)) }
            })
        }
        prefs.edit().putString("v1", o.toString()).apply()
    }
}
