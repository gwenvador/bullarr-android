package io.github.gwenvador.bullarr.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.gwenvador.bullarr.data.BullarrApi
import io.github.gwenvador.bullarr.data.Library
import io.github.gwenvador.bullarr.data.SeriesSummary
import io.github.gwenvador.bullarr.data.Settings
import io.github.gwenvador.bullarr.data.int
import io.github.gwenvador.bullarr.data.parseLibraries
import io.github.gwenvador.bullarr.data.parseSeriesList
import io.github.gwenvador.bullarr.data.SessionAuth
import io.github.gwenvador.bullarr.data.readable
import kotlinx.coroutines.launch

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    init { io.github.gwenvador.bullarr.data.CoverLoader.init(app) }

    // Cache disque de la bibliothèque (liste des bibliothèques et séries de chacune), propre au
    // serveur et au compte : affichée tout de suite au lancement, puis rafraîchie par le réseau.
    private val libCacheDir = java.io.File(app.filesDir, "library_cache").apply { mkdirs() }
    private fun libCacheFile(name: String): java.io.File {
        val who = "${settings.serverUrl}|${settings.authMode}|${settings.username}|${settings.apiKey.hashCode()}"
        val h = java.security.MessageDigest.getInstance("SHA-1").digest(who.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        return java.io.File(libCacheDir, "${h}_$name.json")
    }
    private fun readLibCache(name: String): org.json.JSONArray? =
        runCatching { libCacheFile(name).takeIf { it.isFile }?.readText()?.let { org.json.JSONArray(it) } }.getOrNull()
    private fun writeLibCache(name: String, a: org.json.JSONArray) { runCatching { libCacheFile(name).writeText(a.toString()) } }
    private fun readObjCache(name: String): org.json.JSONObject? =
        runCatching { libCacheFile(name).takeIf { it.isFile }?.readText()?.let { org.json.JSONObject(it) } }.getOrNull()
    private fun writeObjCache(name: String, o: org.json.JSONObject) { runCatching { libCacheFile(name).writeText(o.toString()) } }

    fun readProfileCache(): org.json.JSONObject? = readObjCache("profile")
    fun saveProfileCache(o: org.json.JSONObject) { writeObjCache("profile", o) }

    fun readSeriesDetailCache(id: Int): io.github.gwenvador.bullarr.data.SeriesDetail? =
        seriesDetailCache[id] ?: readObjCache("series_detail_$id")?.let { raw ->
            runCatching { io.github.gwenvador.bullarr.data.parseSeriesDetail(raw) }.getOrNull()?.also { seriesDetailCache[id] = it }
        }

    fun saveSeriesDetail(id: Int, raw: org.json.JSONObject): io.github.gwenvador.bullarr.data.SeriesDetail {
        writeObjCache("series_detail_$id", raw)
        return io.github.gwenvador.bullarr.data.parseSeriesDetail(raw).also { seriesDetailCache[id] = it }
    }

    /** Pré-cache la fiche complète d'une série sur disque (description, métadonnées, tomes) pour le mode hors ligne. */
    fun cacheSeriesDetailAsync(seriesId: Int) {
        val client = onlineApi ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val raw = client.getObject("api/series/$seriesId")
                writeObjCache("series_detail_$seriesId", raw)
                val parsed = io.github.gwenvador.bullarr.data.parseSeriesDetail(raw)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { seriesDetailCache[seriesId] = parsed }
            }
        }
    }

    /** Fiche série minimale construite depuis les copies locales si la fiche serveur n'a pas encore été mise en cache. */
    fun fallbackOfflineDetail(s: SeriesSummary): io.github.gwenvador.bullarr.data.SeriesDetail {
        val localItems = offline.store.list().filter { it.meta.seriesId == s.id || (it.meta.seriesId == null && it.meta.seriesTitle == s.title) }
            .sortedBy { Regex("\\d+").find(it.meta.label.orEmpty())?.value?.toIntOrNull() ?: Int.MAX_VALUE }
        val vols = localItems.map { item ->
            val lbl = item.meta.label?.takeIf { it.isNotBlank() } ?: item.meta.title ?: "Album ${item.meta.volumeId}"
            io.github.gwenvador.bullarr.data.VolumeRow(
                id = item.meta.volumeId, label = lbl, title = item.meta.title?.takeIf { it != s.title && it != lbl },
                owned = true, coverPath = null, fileSize = item.sizeBytes, pageCount = item.meta.pageCount,
                format = null, year = s.year, filename = null,
                number = Regex("\\d+").find(lbl)?.value?.toIntOrNull(),
                isIntegral = lbl.contains("intégrale", ignoreCase = true),
                isHs = lbl.startsWith("HS", ignoreCase = true),
                isEpisode = lbl.contains("épisode", ignoreCase = true),
                isSpecial = false, comicInfo = null, isbn = null, author = s.author, komgaUrl = null,
            )
        }
        return io.github.gwenvador.bullarr.data.SeriesDetail(
            id = s.id, title = s.title, libraryName = selectedLibrary?.name, coverPath = s.coverPath,
            summary = null, status = s.bedethequeStatus, authors = s.author, publishers = null,
            genre = s.genres.joinToString(", ").ifBlank { null }, years = s.year, totalKnown = s.totalKnown,
            monitored = false, completeReason = null, isOneshot = s.isOneshot,
            bedethequeUrl = null, komgaUrl = null, ebdzUrl = null, authorLinks = emptyMap(),
            tags = s.tags, toReadLater = s.toReadLater, isFavorite = s.isFavorite,
            volumes = vols, libraryId = selectedLibrary?.id,
        )
    }

    /** Première page locale d'un album téléchargé de la série (couverture de secours hors ligne). */
    fun offlineFirstCoverFile(seriesId: Int, seriesTitle: String? = null): java.io.File? {
        offline.version
        val item = offline.store.list()
            .filter { it.meta.seriesId == seriesId || (it.meta.seriesId == null && seriesTitle != null && it.meta.seriesTitle == seriesTitle) }
            .minByOrNull { Regex("\\d+").find(it.meta.label.orEmpty())?.value?.toIntOrNull() ?: Int.MAX_VALUE }
            ?: return null
        return offline.store.pageFile(item.meta.volumeId, 1).takeIf { it.isFile && it.length() > 0 }
    }

    /** Pousse au serveur les états de lecture modifiés hors ligne dès le retour en ligne. */
    fun syncDirtyReadingProgress() {
        val client = onlineApi ?: return
        val dirty = reads.dirtyIds()
        if (dirty.isEmpty()) return
        viewModelScope.launch {
            var changed = false
            for (volId in dirty) {
                val st = reads.status(volId)
                val ok = runCatching {
                    when (st) {
                        io.github.gwenvador.bullarr.data.ReadStatus.Read ->
                            client.postObject("api/volumes/$volId/read-status", org.json.JSONObject().put("read", true))
                        io.github.gwenvador.bullarr.data.ReadStatus.Unread ->
                            client.postObject("api/volumes/$volId/read-status", org.json.JSONObject().put("read", false))
                        is io.github.gwenvador.bullarr.data.ReadStatus.InProgress ->
                            client.postObject("api/volumes/$volId/reader/progress", org.json.JSONObject().put("page", st.page + 1).put("completed", false))
                    }
                }.isSuccess
                if (ok) { reads.clearDirty(volId); changed = true }
            }
            if (changed) progressVersion++
        }
    }
    private fun clearLibCache() {
        libCacheDir.listFiles()?.forEach { it.delete() }
        io.github.gwenvador.bullarr.data.CoverLoader.clearDisk()
    }
    /** Séries déjà chargées, par bibliothèque : revenir sur une bibliothèque est instantané. */
    private val seriesByLibrary = HashMap<Int, List<SeriesSummary>>()
    /** Dernières fiches de série ouvertes (albums compris), pour les rouvrir sans attendre. */
    val seriesDetailCache = object : java.util.LinkedHashMap<Int, io.github.gwenvador.bullarr.data.SeriesDetail>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, io.github.gwenvador.bullarr.data.SeriesDetail>?) = size > 60
    }

    var api: BullarrApi? by mutableStateOf(buildApi())
        private set

    private fun buildApi(): BullarrApi? = io.github.gwenvador.bullarr.data.apiFromSettings(settings)

    /** Enregistre le serveur et le mode d'accès ; [cookie] = session déjà ouverte (identifiant ou SSO). */
    fun save(url: String, key: String, mode: String = "key", user: String = "", pass: String = "", cookie: String = "") {
        settings.serverUrl = url.trim()
        settings.apiKey = if (mode == "key") key.trim() else ""
        settings.authMode = mode
        settings.username = user.trim()
        settings.password = pass
        settings.sessionCookie = cookie
        api = buildApi()
        seriesByLibrary.clear(); seriesDetailCache.clear(); clearNewsCache()
        libraries = emptyList(); series = emptyList(); libraryError = null; selectedLibrary = null
        role = null; profileName = null; avatarUrl = null
    }

    /** Oublie la clé, la session et les identifiants (et prévient Bullarr si une session était ouverte). */
    fun logout() {
        val old = api
        val hadSession = settings.authMode != "key" && settings.sessionCookie.isNotBlank()
        settings.lastUrl = settings.serverUrl
        if (hadSession && old != null) {
            val cookie = settings.sessionCookie
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    BullarrApi.client.newCall(okhttp3.Request.Builder().url(old.absoluteUrl("logout")).header("Cookie", cookie).build()).execute().close()
                }
            }
        }
        runCatching { android.webkit.CookieManager.getInstance().removeAllCookies(null) }
        clearLibCache(); seriesByLibrary.clear(); seriesDetailCache.clear()
        settings.serverUrl = ""; settings.apiKey = ""; settings.authMode = "key"
        settings.username = ""; settings.password = ""; settings.sessionCookie = ""
        api = null
        libraries = emptyList(); series = emptyList(); libraryError = null; selectedLibrary = null
        role = null; profileName = null; avatarUrl = null; section = Section.Library
    }

    /** Connexion SSO par navigateur : état affiché sur l'écran de connexion. */
    var ssoBusy by mutableStateOf(false)
    var ssoError by mutableStateOf<String?>(null)

    /** Appelé quand le navigateur renvoie bullarr://auth?code=… : échange le code et ouvre la session. */
    fun completeSso(code: String) {
        val url = settings.serverUrl.ifBlank { settings.lastUrl }
        if (url.isBlank()) { ssoError = "URL du serveur inconnue : saisissez-la puis relancez le SSO."; return }
        ssoBusy = true; ssoError = null
        viewModelScope.launch {
            try {
                val probe = BullarrApi(url, "", SessionAuth(""))
                val cookie = probe.exchangeAppCode(code)
                val check = BullarrApi(url, "", SessionAuth(cookie))
                if (check.getObject("api/auth/me").optJSONObject("user") == null) throw io.github.gwenvador.bullarr.data.ApiException("Le serveur n'a pas reconnu la session SSO.")
                save(url, "", "oidc", cookie = cookie)
            } catch (e: Exception) {
                ssoError = e.readable()
            } finally {
                ssoBusy = false
            }
        }
    }

    val search = SearchState(viewModelScope) { api }

    /** Incrémenté à la fermeture du lecteur : les listes relisent l'état de lecture. */
    var progressVersion by mutableStateOf(0)

    /** « Continuer la lecture » lu dans Komga, gardé d'une page à l'autre ; null tant qu'il n'est pas chargé. */
    var keepReading by mutableStateOf<List<io.github.gwenvador.bullarr.data.RecentRead>?>(null)
    /** Komga désactivé ou serveur injoignable : on montre les albums commencés sur l'appareil. */
    var keepReadingLocal by mutableStateOf(false)
    val reads by lazy { io.github.gwenvador.bullarr.data.ReadingProgress(app) }

    /** Version installée (versionName) et build. */
    val installedVersion: String = runCatching {
        val i = app.packageManager.getPackageInfo(app.packageName, 0)
        "${i.versionName} (build ${i.longVersionCode})"
    }.getOrDefault("inconnue")
    private val installedName: String = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "0"

    var update by mutableStateOf<io.github.gwenvador.bullarr.data.UpdateState>(io.github.gwenvador.bullarr.data.UpdateState.Idle); private set

    fun checkUpdate() {
        update = io.github.gwenvador.bullarr.data.UpdateState.Checking
        viewModelScope.launch {
            update = try {
                val latest = io.github.gwenvador.bullarr.data.UpdateChecker.latest()
                if (latest != null && io.github.gwenvador.bullarr.data.compareVersions(latest.version, installedName) > 0)
                    io.github.gwenvador.bullarr.data.UpdateState.Available(latest)
                else io.github.gwenvador.bullarr.data.UpdateState.UpToDate(latest)
            } catch (e: Exception) {
                io.github.gwenvador.bullarr.data.UpdateState.Failed(e.readable())
            }
        }
    }

    /** Albums copiés pour la lecture hors ligne. */
    /** Portée propre à l'app (pas au ViewModel) : les téléchargements survivent à la fermeture de l'écran. */
    val offline = io.github.gwenvador.bullarr.data.OfflineManager(
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate),
        { api }, io.github.gwenvador.bullarr.data.OfflineStore(app),
        onDownloaded = { meta -> meta.seriesId?.let { cacheSeriesDetailAsync(it) } },
    ).also { io.github.gwenvador.bullarr.data.DownloadService.manager = it }

    init {
        // Démarre le service au premier plan dès qu'un téléchargement tourne.
        viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow { offline.active.values.any { it.error == null && !it.paused } }
                .collect { running -> if (running) io.github.gwenvador.bullarr.data.DownloadService.start(app) }
        }
    }

    // Mode hors ligne : pas de réseau, ou serveur Bullarr injoignable. L'app n'affiche alors que
    // ce qui est disponible sur l'appareil (albums téléchargés, lecteur).
    /** Un réseau est disponible (Wi-Fi, mobile, Ethernet, VPN). */
    var hasNetwork by mutableStateOf(true); private set
    /** Dernière sonde du serveur : il a répondu (même par une erreur HTTP). */
    var serverReachable by mutableStateOf(true); private set
    /** Connecté à un serveur mais sans pouvoir le joindre. */
    val offlineMode: Boolean get() = api != null && (!hasNetwork || !serverReachable)
    /** Client utilisable seulement quand le serveur est joignable. */
    val onlineApi: BullarrApi? get() = api?.takeIf { !offlineMode }

    init {
        runCatching {
            val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
            val networks = java.util.Collections.synchronizedSet(HashSet<android.net.Network>())
            fun update() {
                val now = networks.isNotEmpty()
                viewModelScope.launch {
                    val changed = now != hasNetwork
                    hasNetwork = now
                    // Retour du réseau : on revérifie tout de suite le serveur.
                    if (changed && now) probeServer()
                }
            }
            hasNetwork = cm.activeNetwork != null
            cm.registerNetworkCallback(
                android.net.NetworkRequest.Builder().addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) { networks.add(network); update() }
                    override fun onLost(network: android.net.Network) { networks.remove(network); update() }
                },
            )
        }
    }

    /** Vérifie que le serveur répond (timeout court) ; toute réponse HTTP compte comme joignable. */
    suspend fun probeServer() {
        val client = api ?: run { serverReachable = true; return }
        if (!hasNetwork) { serverReachable = false; return }
        val url = runCatching { client.absoluteUrl("api/auth/me") }.getOrNull() ?: return
        serverReachable = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                BullarrApi.client.newBuilder()
                    .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
                    .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                    .newCall(okhttp3.Request.Builder().url(url).header("Accept", "application/json").build())
                    .execute().close()
                true
            } catch (_: java.io.IOException) { false }
        }
    }

    /** Tome ouvert dans le lecteur plein écran, par-dessus toute l'app. */
    var reading by mutableStateOf<ReaderTarget?>(null)

    // Navigation : les 5 rubriques de la barre latérale web, chacune avec ses sous-onglets.
    var section by mutableStateOf(Section.Library)
    val subTab = androidx.compose.runtime.mutableStateMapOf<Section, Int>()
    /** Déplacements de série vers une autre bibliothèque en cours : id de série → nom de la bibliothèque cible. */
    val seriesMoves = androidx.compose.runtime.mutableStateMapOf<Int, String>()
    /** Fiche série ouverte par-dessus la rubrique courante. */
    var openSeries by mutableStateOf<SeriesSummary?>(null)

    fun goToSearch() { openSeries = null; section = Section.Search }

    // Compte connecté (/api/auth/me) : rôle, nom et avatar. Un lecteur ne voit que la
    // bibliothèque, ses demandes et quelques réglages (le serveur lui refuse le reste).
    var role by mutableStateOf<String?>(null); private set
    var profileName by mutableStateOf<String?>(null)
    var avatarUrl by mutableStateOf<String?>(null)
    val isReader get() = role == "reader"

    suspend fun loadMe() {
        val client = api ?: return
        runCatching { client.getObject("api/auth/me") }.onSuccess { me ->
            role = me.optString("role").ifBlank { "admin" }
            val p = me.optJSONObject("profile")
            val u = me.optJSONObject("user")
            profileName = p?.optString("name")?.ifBlank { null } ?: u?.optString("name")?.ifBlank { null } ?: u?.optString("email")?.ifBlank { null }
            avatarUrl = p?.optString("avatar_url")?.ifBlank { null }
            if (isReader && section !in sections()) { section = Section.Library; openSeries = null }
        }
    }

    /**
     * Lien vers une page du site (partagé vers l'app, ou bullarr://series/12) : ouvre l'écran équivalent.
     * Renvoie un message d'erreur, ou null si le lien est pris en charge.
     */
    fun openWebLink(uri: android.net.Uri): String? {
        val path: String = when (uri.scheme?.lowercase()) {
            "bullarr" -> "/" + listOfNotNull(uri.host, uri.path?.trim('/')?.ifBlank { null }).joinToString("/")
            "http", "https" -> {
                val server = runCatching { android.net.Uri.parse(settings.serverUrl.trim().let { if ("://" in it) it else "http://$it" }) }.getOrNull()
                if (server?.host == null || !server.host.equals(uri.host, ignoreCase = true)) return "Ce lien n'est pas une page de votre serveur Bullarr"
                // Bullarr servi sous un sous-chemin (https://hote/bullarr/…) : on retire ce préfixe.
                val base = server.path?.trimEnd('/').orEmpty()
                (uri.path ?: "/").removePrefix(base).ifBlank { "/" }
            }
            else -> return "Lien non pris en charge"
        }
        val parts = path.trim('/').split('/').filter { it.isNotBlank() }
        fun go(sec: Section, sub: String? = null) {
            if (sec !in sections()) return
            openSeries = null; section = sec
            sub?.let { name -> subsOf(sec).indexOf(name).takeIf { it >= 0 }?.let { subTab[sec] = it } }
        }
        when (parts.firstOrNull()) {
            null, "" -> go(Section.Library)
            "series" -> {
                val id = parts.getOrNull(1)?.toIntOrNull() ?: return "Série introuvable dans le lien"
                section = Section.Library
                openSeriesById(id, series.firstOrNull { it.id == id }?.title ?: "Série")
            }
            "library" -> {
                go(Section.Library)
                parts.getOrNull(1)?.toIntOrNull()?.let { id -> libraries.firstOrNull { it.id == id }?.let { selectLibrary(it) } }
            }
            "activity", "import" -> go(Section.Tracking, "Activité")
            "nouveautes", "ebdz-nouveautes" -> go(Section.Tracking, "Nouveautés")
            "validation" -> go(Section.Tracking, "Validation")
            "history" -> go(Section.Tracking, "Historique")
            "demandes" -> if (isReader) go(Section.Requests) else go(Section.Tracking, "Validation")
            "discover" -> go(Section.Search)
            "bedetheque-enrich" -> go(Section.Actions, "Enrichir")
            "missing-monitor" -> go(Section.Actions, "Surveillance")
            "verification" -> go(Section.Actions, "Vérification")
            "upscaling" -> go(Section.Actions, "Upscaling")
            "profil" -> go(Section.Config, "Profil")
            "settings" -> go(Section.Config)
            else -> go(Section.Library)
        }
        return null
    }

    /** Rubriques de la barre du bas selon le rôle et l'état de connexion. */
    fun sections(): List<Section> = when {
        offlineMode -> listOf(Section.Library, Section.Config)
        isReader -> listOf(Section.Library, Section.Requests, Section.Config)
        else -> listOf(Section.Library, Section.Search, Section.Tracking, Section.Actions, Section.Config)
    }

    /** Sous-onglets d'une rubrique selon le rôle et le mode hors ligne. */
    fun subsOf(s: Section): List<String> = when {
        s == Section.Config && offlineMode -> listOf("Profil", "Apparence", "Upscaling", "À propos")
        s == Section.Config && isReader -> listOf("Profil", "Apparence", "À propos")
        else -> s.subs
    }

    /** Demandes de BD et de comptes à valider (administrateurs). */
    var requestCount by androidx.compose.runtime.mutableIntStateOf(0)

    fun openSeriesById(id: Int, title: String) {
        openSeries = series.firstOrNull { it.id == id }
            ?: SeriesSummary(id, title, null, null, null, 0, null, 0, false, "")
    }
    val downloads = DownloadController(viewModelScope) { api }

    fun coverUrl(path: String?): String? = path?.let { p -> api?.absoluteUrl(p) }

    // Bibliothèque : gardée en mémoire entre les onglets (la liste complète pèse ~1 Mo).
    var libraries by mutableStateOf<List<Library>>(emptyList()); private set
    var selectedLibrary by mutableStateOf<Library?>(null); private set
    var series by mutableStateOf<List<SeriesSummary>>(emptyList()); private set

    /** Séries ajoutées depuis Bédéthèque pendant la session (url) : restent « ajoutées » même si le serveur ne le sait pas encore. */
    var addedBedethequeUrls by mutableStateOf(setOf<String>()); private set
    fun markAdded(url: String) { addedBedethequeUrls = addedBedethequeUrls + url }
    var libraryLoading by mutableStateOf(false); private set
    var libraryError by mutableStateOf<String?>(null); private set
    /** Validations manuelles en attente (badge de l'onglet Suivi). */
    var reviewCount by androidx.compose.runtime.mutableIntStateOf(0)
    var importCount by androidx.compose.runtime.mutableIntStateOf(0)
    var newsCount by androidx.compose.runtime.mutableIntStateOf(0)
    var activityCount by androidx.compose.runtime.mutableIntStateOf(0)
    private val badgePrefs = app.getSharedPreferences("badges", android.content.Context.MODE_PRIVATE)

    /** Nouveautés : comme sur le web, « nouveau » = arrivé depuis la dernière ouverture de l'onglet. */
    fun markNewsSeen() {
        badgePrefs.edit().putString("newsSeen", java.time.Instant.now().toString()).apply()
        newsCount = 0
    }

    /** Pastilles des onglets de Suivi (mêmes sources que les badges du web : nav.js). */
    suspend fun refreshBadges() {
        val client = api ?: return
        if (isReader) return
        try { requestCount = client.getObject("api/requests/pending-count").int("total") ?: 0 } catch (_: Exception) {}
        try { reviewCount = client.getObject("api/auto-acquire/reviews/count").int("count") ?: 0 } catch (_: Exception) {}
        var waiting: io.github.gwenvador.bullarr.data.ImportPendingCount? = null
        try {
            waiting = io.github.gwenvador.bullarr.data.parsePendingCount(client.getObject("api/import/pending-count"))
            importCount = waiting.waitingFiles
        } catch (_: Exception) {}
        try {
            val since = badgePrefs.getString("newsSeen", null) ?: java.time.Instant.now().toString().also { badgePrefs.edit().putString("newsSeen", it).apply() }
            newsCount = client.getObject("api/ebdz/nouveautes/new-count", mapOf("since" to since)).int("count") ?: 0
        } catch (_: Exception) {}
        try {
            val st = io.github.gwenvador.bullarr.data.parseActivity(client.getObject("api/activity/status"))
            // Pastille = ce qui attend une action (section « À traiter ») : fichiers sur le disque, plus
            // les téléchargements à corriger qui ne sont ni chez le client ni déjà comptés comme fichier.
            val files = waiting?.waiting.orEmpty()
            val seen = files.mapNotNull { it.trackingId }.toSet() + st.clients.flatMap { c -> c.items.mapNotNull { it.trackingId } }
            activityCount = files.size + st.pending.count { p ->
                p.id !in seen && ((p.status == "completed" && (p.needsVolume || p.needsSeries)) || p.exhausted || p.status == "failed")
            }
        } catch (_: Exception) {}
    }
    var query by mutableStateOf("")
    /** Où cherche la recherche de la bibliothèque : nom de la série (titre, auteur, univers) et/ou tags. */
    var searchInName by mutableStateOf(true)
    var searchInTags by mutableStateOf(true)
    var filters by mutableStateOf(LibraryFilters())
    /** Séries dans l'ordre affiché par la bibliothèque : le glissement passe à la voisine. */
    var visibleSeries: List<SeriesSummary> = emptyList()
    private val libPrefs = app.getSharedPreferences("library", android.content.Context.MODE_PRIVATE)
    /** Tri de la bibliothèque, conservé entre les ouvertures (par défaut : date, plus récent d'abord). */
    var sort by mutableStateOf(LibrarySort.entries.firstOrNull { it.name == libPrefs.getString("sort", null) } ?: LibrarySort.Date)
        private set
    var sortDesc by mutableStateOf(libPrefs.getBoolean("sortDesc", LibrarySort.Date.defaultDesc))
        private set
    /** Bibliothèque en grille de couvertures plutôt qu'en liste ; conservé entre les ouvertures. */
    var libraryGrid by mutableStateOf(libPrefs.getBoolean("grid", false))
        private set
    fun chooseLibraryGrid(on: Boolean) { libraryGrid = on; libPrefs.edit().putBoolean("grid", on).apply() }
    /** Largeur minimale d'une miniature de la grille (dp), réglée par le curseur ; conservée sur l'appareil. */
    var libraryCellSize by mutableStateOf(libPrefs.getFloat("cellSize", 108f))
        private set
    fun chooseLibraryCellSize(dp: Float) { libraryCellSize = dp; libPrefs.edit().putFloat("cellSize", dp).apply() }

    /** Hors ligne en grille de miniatures plutôt qu'en liste ; conservé entre les ouvertures. */
    var offlineGrid by mutableStateOf(libPrefs.getBoolean("offlineGrid", false))
        private set
    fun chooseOfflineGrid(on: Boolean) { offlineGrid = on; libPrefs.edit().putBoolean("offlineGrid", on).apply() }
    var offlineCellSize by mutableStateOf(libPrefs.getFloat("offlineCellSize", 108f))
        private set
    fun chooseOfflineCellSize(dp: Float) { offlineCellSize = dp; libPrefs.edit().putFloat("offlineCellSize", dp).apply() }

    // Cache mémoire de Nouveautés : évite de recharger et perdre l'état en changeant d'onglet.
    val newsFeeds = androidx.compose.runtime.mutableStateMapOf<io.github.gwenvador.bullarr.data.NewsType, List<io.github.gwenvador.bullarr.data.NewsItem>>()
    val newsInlineOrigins = androidx.compose.runtime.mutableStateMapOf<String, org.json.JSONObject>()
    var newsRssNote by mutableStateOf<String?>(null)
    var newsHasMoreEbdz by mutableStateOf(false)
    var newsFullWindow by mutableStateOf(false)
    var newsDaysWindow by androidx.compose.runtime.mutableIntStateOf(60)
    fun clearNewsCache() {
        newsFeeds.clear(); newsInlineOrigins.clear()
        newsRssNote = null; newsHasMoreEbdz = false; newsFullWindow = false; newsDaysWindow = 60
    }
    fun setSort(o: LibrarySort, desc: Boolean) {
        sort = o; sortDesc = desc
        libPrefs.edit().putString("sort", o.name).putBoolean("sortDesc", desc).apply()
    }

    /** Séries d'une bibliothèque (cache mémoire, sinon réseau) : choix d'une série cible. */
    suspend fun librarySeries(libraryId: Int): List<SeriesSummary> {
        seriesByLibrary[libraryId]?.let { return it }
        val client = api ?: return emptyList()
        return parseSeriesList(client.getArray("api/library/$libraryId/series")).also { seriesByLibrary[libraryId] = it }
    }

    fun loadLibrary(force: Boolean = false, library: Library? = selectedLibrary) {
        val client = api ?: return
        if (libraryLoading || (!force && series.isNotEmpty() && library == selectedLibrary)) return
        // Affichage immédiat depuis le cache (mémoire, sinon disque), puis rafraîchissement réseau.
        if (libraries.isEmpty()) readLibCache("libraries")?.let { runCatching { libraries = parseLibraries(it) } }
        val target = library?.let { l -> libraries.firstOrNull { it.id == l.id } } ?: libraries.firstOrNull()
        if (target != null && series.isEmpty()) {
            selectedLibrary = target
            (seriesByLibrary[target.id] ?: readLibCache("series_${target.id}")?.let { runCatching { parseSeriesList(it) }.getOrNull() })
                ?.let { series = it; seriesByLibrary[target.id] = it }
        }
        // Hors ligne : s'arrête au cache disque sans tenter d'appel réseau ni afficher d'erreur.
        if (offlineMode) { libraryError = null; libraryLoading = false; return }
        libraryLoading = true; libraryError = null
        viewModelScope.launch {
            try {
                val libs = run {
                    client.getArray("api/libraries").also { writeLibCache("libraries", it) }.let { parseLibraries(it) }
                }
                libraries = libs
                val lib = library?.let { l -> libs.firstOrNull { it.id == l.id } } ?: libs.firstOrNull()
                if (lib?.id != selectedLibrary?.id) series = emptyList()
                selectedLibrary = lib
                if (lib == null) series = emptyList() else {
                    val raw = client.getArray("api/library/${lib.id}/series")
                    writeLibCache("series_${lib.id}", raw)
                    val fresh = parseSeriesList(raw)
                    seriesByLibrary[lib.id] = fresh
                    // L'utilisateur a pu changer de bibliothèque pendant le chargement.
                    if (selectedLibrary?.id == lib.id) series = fresh
                }
            } catch (e: Exception) {
                // Hors réseau avec un cache : on garde la liste en cache sans bandeau d'erreur bloquant.
                if (series.isEmpty()) libraryError = e.readable()
            } finally {
                libraryLoading = false
            }
        }
    }

    /** Met à jour une ligne de la bibliothèque après une modification faite sur sa fiche, sans recharger. */
    fun updateSeriesRow(id: Int, change: (SeriesSummary) -> SeriesSummary) {
        series = series.map { if (it.id == id) change(it) else it }
        selectedLibrary?.let { seriesByLibrary[it.id] = series }
    }

    fun selectLibrary(lib: Library) {
        if (lib.id == selectedLibrary?.id) return
        series = emptyList()
        // Affiche aussitôt la version en cache puis la rafraîchit.
        loadLibrary(force = true, library = lib)
    }
}
