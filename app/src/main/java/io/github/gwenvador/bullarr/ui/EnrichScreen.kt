package io.github.gwenvador.bullarr.ui

import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.LibraryAddCheck
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Search
import io.github.gwenvador.bullarr.ui.FilterChip
import androidx.compose.material3.HorizontalDivider
import io.github.gwenvador.bullarr.ui.Icon
import io.github.gwenvador.bullarr.ui.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.gwenvador.bullarr.data.bool
import io.github.gwenvador.bullarr.data.int
import io.github.gwenvador.bullarr.data.objects
import io.github.gwenvador.bullarr.data.parseLibraries
import io.github.gwenvador.bullarr.data.readable
import io.github.gwenvador.bullarr.data.str
import kotlinx.coroutines.launch
import org.json.JSONObject

// Page « Enrichir » de Bullarr (bedetheque-enrich.html) : Indispensables BD, Panthéon,
// Thèmes, Top 100 BDGest, Par auteur. Ajout d'une série : POST /api/bedetheque/add-series.

private val ENRICH_TABS = listOf("Indispensables BD", "Panthéon", "Thèmes", "Top 100 BDGest", "Par auteur")
private val CATEGORIES = listOf("all" to "Tous", "franco-belge" to "Franco-belge", "comics" to "Comics", "manga" to "Manga")
private val PANTHEON_CATEGORIES = CATEGORIES + ("fondateurs" to "Fondateurs")
private val BDGEST_ORIGINS = listOf("general" to "Général", "franco-belge" to "Franco-belge", "manga" to "Manga", "comics" to "Comics")

/** Drapeau pour Franco-belge (France), Comics (États-Unis) et Manga (Japon) ; icônes pour Tous/Général et Fondateurs. */
@Composable
private fun OriginLabel(key: String, label: String) {
    val flag = when (key) { "franco-belge" -> "bd"; "manga" -> "manga"; "comics" -> "comics"; else -> null }
    when {
        flag != null -> Logo(flag, label, 24.dp, tip = false)
        key == "fondateurs" -> Icon(Icons.Outlined.EmojiEvents, contentDescription = label, modifier = Modifier.size(22.dp))
        else -> Icon(Icons.Outlined.Public, contentDescription = label, modifier = Modifier.size(22.dp))
    }
}

/** Série affichée dans une liste d'Enrichir, quel que soit l'onglet d'origine. */
private data class Discovery(
    val title: String,
    val meta: String?,
    val summary: String?,
    val cover: String?,
    val rank: Int?,
    val url: String?,
    val seriesId: Int?,
    val inLibrary: Boolean,
)

private fun discovery(o: JSONObject, meta: List<String?>) = Discovery(
    title = o.str("title") ?: "(sans titre)",
    meta = meta.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null },
    summary = o.str("summary"),
    cover = o.str("cover"),
    rank = o.int("rank"),
    url = o.str("url") ?: o.str("bedetheque_url"),
    seriesId = o.int("series_id"),
    inLibrary = o.bool("already_in_library") == true || o.bool("already_owned") == true || o.int("series_id") != null,
)

private data class Author(val name: String, val url: String?, val meta: String?, val rank: Int?, val owned: Boolean)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EnrichScreen(vm: AppViewModel, snackbar: SnackbarHostState, onOpenSeries: (Int, String) -> Unit) {
    val api = vm.api ?: return
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var category by rememberSaveable { mutableStateOf("all") }
    var pantheonCategory by rememberSaveable { mutableStateOf("all") }
    var bdgestOrigin by rememberSaveable { mutableStateOf("general") }
    var bdgestYear by rememberSaveable { mutableIntStateOf(java.time.Year.now().value) }
    var authorQuery by rememberSaveable { mutableStateOf("") }
    // Texte tapé : filtre tout de suite la liste des auteurs de la base ; « Rechercher » interroge Bédéthèque.
    var authorDraft by rememberSaveable { mutableStateOf(authorQuery) }
    // Pile de navigation interne : thème ouvert, auteur ouvert.
    var theme by remember { mutableStateOf<Pair<String, String>?>(null) }
    var author by remember { mutableStateOf<Author?>(null) }

    val cache = remember { mutableStateMapOf<String, Any>() }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    // Ajouts mémorisés dans le ViewModel : l'icône reste « ajoutée » en changeant d'onglet ou de vue.
    val added = vm.addedBedethequeUrls
    var adding by remember { mutableStateOf(setOf<String>()) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val focus = LocalFocusManager.current

    // Clé de la vue courante ; chaque vue n'est chargée qu'une fois (tirer pour rafraîchir côté web).
    val key = when {
        author != null -> "author:${author!!.url}"
        theme != null -> "theme:${theme!!.first}"
        tab == 0 -> "ind:$category"
        tab == 1 -> "pan:$pantheonCategory"
        tab == 2 -> "themes"
        tab == 3 -> "bdgest:$bdgestYear:$bdgestOrigin"
        else -> "authors:${authorQuery.trim()}"
    }

    LaunchedEffect(api, key, attempt) {
        if (cache[key] != null) return@LaunchedEffect
        loading = true; error = null
        try {
            cache[key] = when {
                key.startsWith("author:") -> api.getObject("api/bedetheque/authors/albums", mapOf("url" to author!!.url!!))
                    .optJSONArray("albums").objects().map {
                        val years = listOfNotNull(it.str("year_start"), it.str("year_end")).distinct().joinToString(" – ")
                        discovery(it, listOf(years.ifBlank { null }, it.str("flag_country")))
                    }
                key.startsWith("theme:") -> api.getObject("api/bedetheque/theme", mapOf("slug" to theme!!.first))
                    .optJSONArray("items").objects().map { discovery(it, listOf(it.str("authors"), it.str("origin"), it.str("note"))) }
                key.startsWith("ind:") -> api.getObject("api/bedetheque/indispensables", mapOf("category" to category))
                    .optJSONArray("items").objects().map { discovery(it, listOf(it.str("genre"), it.str("category"))) }
                key.startsWith("pan:") -> api.getObject("api/bedetheque/pantheon", mapOf("category" to pantheonCategory))
                    .optJSONArray("items").objects().map {
                        Author(it.str("name") ?: "?", it.str("url"),
                            listOfNotNull(it.str("professions"), it.str("country"), it.str("dates"), it.str("notable_works")).joinToString(" · ").ifBlank { null },
                            it.int("rank"), it.bool("already_owned") == true)
                    }
                key == "themes" -> api.getObject("api/bedetheque/themes").optJSONArray("groups").objects().map { g ->
                    (g.str("name") ?: "") to g.optJSONArray("themes").objects().map { (it.str("slug") ?: "") to (it.str("name") ?: "") }
                }
                key.startsWith("bdgest:") -> api.getObject("api/bdgest/top-annuel", mapOf("annee" to bdgestYear.toString(), "origine" to bdgestOrigin))
                    .optJSONArray("items").objects().map { discovery(it, listOf(it.str("volume_label"), it.str("publisher"), it.str("release_date"), it.str("votes"))) }
                // Sans recherche : auteurs connus de la base (séries de la bibliothèque), comme le site.
                key == "authors:" -> api.getObject("api/bedetheque/authors/list")
                    .optJSONArray("authors").objects().map { Author(it.str("name") ?: "?", it.str("url"), null, null, false) }
                else -> api.getObject("api/bedetheque/authors/search", mapOf("q" to authorQuery.trim()))
                    .optJSONArray("results").objects().map { Author(it.str("name") ?: "?", it.str("url"), null, null, false) }
            }
        } catch (e: Exception) { error = e.readable() }
        loading = false
    }

    fun add(d: Discovery) {
        val url = d.url ?: return
        if (url in adding) return
        adding = adding + url
        scope.launch {
            try {
                val lib = parseLibraries(api.getArray("api/libraries")).firstOrNull() ?: throw IllegalStateException("Aucune bibliothèque")
                val o = api.postObject("api/bedetheque/add-series", JSONObject().put("url", url).put("library_id", lib.id))
                vm.markAdded(url)
                // La fiche de la série ajoutée s'ouvre (le message reste visible au retour).
                o.int("series_id")?.let { id -> vm.section = Section.Library; vm.openSeriesById(id, d.title) }
                val msg = if (o.bool("already_exists") == true) "« ${d.title} » est déjà dans ${lib.name}."
                    else "« ${d.title} » ajoutée à ${lib.name}" + if (o.optBoolean("auto_acquire_started")) ", recherche des tomes lancée." else "."
                snackbar.showSnackbar(msg)
            } catch (e: Exception) { snackbar.showSnackbar(e.readable()) }
            adding = adding - url
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ENRICH_TABS.forEachIndexed { i, label ->
                FilterChip(selected = tab == i, onClick = { tab = i; theme = null; author = null }, label = { Text(label) })
            }
        }
        // En-tête de vue : retour quand un thème ou un auteur est ouvert, sinon filtres de l'onglet.
        when {
            author != null || theme != null -> Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (author != null) author = null else theme = null }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Retour")
                }
                Text(author?.name ?: theme!!.second, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            tab == 0 -> FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CATEGORIES.forEach { (k, l) -> FilterChip(selected = category == k, onClick = { category = k }, label = { OriginLabel(k, l) }) }
            }
            tab == 1 -> FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PANTHEON_CATEGORIES.forEach { (k, l) -> FilterChip(selected = pantheonCategory == k, onClick = { pantheonCategory = k }, label = { OriginLabel(k, l) }) }
            }
            // Année et origine sur une seule ligne (défilante) : la liste commence plus haut.
            tab == 3 -> Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(end = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { bdgestYear-- }, enabled = bdgestYear > 2000, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.ChevronLeft, contentDescription = "Année précédente") }
                    Text("$bdgestYear", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = { bdgestYear++ }, enabled = bdgestYear < java.time.Year.now().value, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.ChevronRight, contentDescription = "Année suivante") }
                }
                BDGEST_ORIGINS.forEach { (k, l) ->
                    FilterChip(selected = bdgestOrigin == k, onClick = { bdgestOrigin = k }, label = { OriginLabel(k, l) })
                }
            }
            tab == 4 -> {
                CompactSearchField(
                    authorDraft, { authorDraft = it; if (it.isBlank()) authorQuery = "" }, "Filtrer ou chercher un auteur…",
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); authorQuery = authorDraft }),
                )
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
        error?.let { ErrorCard(it, Modifier.padding(16.dp), onRetry = { cache.remove(key); attempt++ }) }

        @Suppress("UNCHECKED_CAST")
        val data = cache[key]
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp)) {
            when {
                key == "themes" -> (data as? List<Pair<String, List<Pair<String, String>>>>)?.forEach { (group, themes) ->
                    item(key = "g-$group") { Text(group, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp)) }
                    item(key = "t-$group") {
                        // Pastilles serrées (pas de marge tactile de 48 dp entre les lignes) : bien plus de thèmes par écran.
                        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            themes.forEach { (slug, name) ->
                                // Pas de Surface(onClick) : elle impose 48 dp de haut (marge tactile) et espace les lignes.
                                val pill = androidx.compose.foundation.shape.RoundedCornerShape(50)
                                Text(
                                    name, style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.clip(pill).background(MaterialTheme.colorScheme.surfaceContainerHigh, pill)
                                        .clickable { theme = slug to name }.padding(horizontal = 12.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }
                key.startsWith("pan:") || key.startsWith("authors:") -> {
                    // Liste de la base filtrée pendant la frappe (sans accents ni casse).
                    val words = io.github.gwenvador.bullarr.data.normalize(authorDraft).split(' ').filter { it.isNotBlank() }
                    (data as? List<Author>)?.let { all -> if (key == "authors:" && words.isNotEmpty()) all.filter { a -> io.github.gwenvador.bullarr.data.normalize(a.name).let { n -> words.all { it in n } } } else all }?.let { list ->
                        if (list.isEmpty()) item {
                            if (key == "authors:") EmptyState("Aucun auteur de la base ne correspond", "Appuyez sur Rechercher du clavier pour chercher sur Bédéthèque.")
                            else EmptyState("Aucun auteur trouvé")
                        }
                        items(list) { a ->
                            Row(
                                Modifier.fillMaxWidth().clickable(enabled = a.url != null) { author = a }.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                a.rank?.let { Text("$it", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(36.dp)) }
                                Column(Modifier.weight(1f)) {
                                    Text(a.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    a.meta?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                                }
                                if (a.owned) IconTag(Icons.Outlined.LibraryAddCheck, "En bibliothèque", MaterialTheme.colorScheme.secondary)
                                Icon(Icons.Outlined.ChevronRight, contentDescription = "Voir ses séries", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
                else -> (data as? List<Discovery>)?.let { list ->
                    if (list.isEmpty()) item { EmptyState("Aucune série") }
                    items(list) { d ->
                        DiscoveryRow(
                            d, inLibrary = d.inLibrary || d.url in added, busy = d.url in adding,
                            onOpen = {
                                if (d.seriesId != null) onOpenSeries(d.seriesId, d.title)
                                else d.url?.let { runCatching { uri.openUri(it) } }
                            },
                            onAdd = { add(d) },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoveryRow(d: Discovery, inLibrary: Boolean, busy: Boolean, onOpen: () -> Unit, onAdd: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        d.rank?.let { Text("$it", style = MaterialTheme.typography.titleMedium, color = cs.primary, modifier = Modifier.width(36.dp)) }
        if (d.cover != null) {
            Cover(d.cover, 44.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(d.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            d.meta?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            d.summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        when {
            inLibrary -> IconTag(Icons.Outlined.LibraryAddCheck, "En bibliothèque", cs.secondary)
            d.url != null -> IconButton(onClick = onAdd, enabled = !busy) { Icon(Icons.Outlined.Add, contentDescription = "Ajouter à la bibliothèque") }
        }
    }
}
