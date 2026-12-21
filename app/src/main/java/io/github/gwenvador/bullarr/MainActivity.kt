package io.github.gwenvador.bullarr

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.material.icons.Icons
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.automirrored.outlined.Login
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import io.github.gwenvador.bullarr.ui.Icon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.gwenvador.bullarr.ui.ActivityScreen
import io.github.gwenvador.bullarr.ui.AppViewModel
import io.github.gwenvador.bullarr.ui.ConfigScreen
import io.github.gwenvador.bullarr.ui.WebSettingsScreen
import io.github.gwenvador.bullarr.data.CLIENTS
import io.github.gwenvador.bullarr.data.IMPORTS
import io.github.gwenvador.bullarr.data.ACCESS
import io.github.gwenvador.bullarr.data.INTEGRATIONS
import io.github.gwenvador.bullarr.data.INDEXERS
import io.github.gwenvador.bullarr.data.MONITOR
import io.github.gwenvador.bullarr.data.NOTIFICATIONS
import io.github.gwenvador.bullarr.data.SEARCH
import io.github.gwenvador.bullarr.ui.BullarrTheme
import io.github.gwenvador.bullarr.ui.DownloadDialogs
import io.github.gwenvador.bullarr.ui.EnrichScreen
import io.github.gwenvador.bullarr.ui.HistoryScreen
import io.github.gwenvador.bullarr.ui.LibraryScreen
import io.github.gwenvador.bullarr.ui.LoginScreen
import io.github.gwenvador.bullarr.ui.MonitorScreen
import io.github.gwenvador.bullarr.ui.NewsScreen
import io.github.gwenvador.bullarr.ui.OfflineScreen
import io.github.gwenvador.bullarr.ui.ReaderScreen
import io.github.gwenvador.bullarr.ui.SearchScreen
import io.github.gwenvador.bullarr.ui.Section
import io.github.gwenvador.bullarr.ui.SeriesScreen
import io.github.gwenvador.bullarr.ui.VerificationScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Android 13+ : sans cette autorisation, la notification de téléchargement reste masquée.
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        io.github.gwenvador.bullarr.ui.ThemePref.init(this)
        setContent { BullarrTheme { BullarrApp() } }
        handleAuthIntent(intent)
        handleLinkIntent(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleAuthIntent(intent)
        handleLinkIntent(intent)
    }

    /**
     * Lien d'une page du site : partagé vers l'app (« Partager → Bullarr », texte contenant l'adresse)
     * ou ouvert en bullarr://series/12. Aucune adresse de serveur n'est écrite dans l'APK.
     */
    private fun handleLinkIntent(intent: android.content.Intent?) {
        intent ?: return
        val uri: android.net.Uri = when (intent.action) {
            android.content.Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(android.content.Intent.EXTRA_TEXT) ?: return
                val url = Regex("""(https?|bullarr)://\S+""").find(text)?.value ?: run {
                    android.widget.Toast.makeText(this, "Aucun lien dans le texte partagé", android.widget.Toast.LENGTH_SHORT).show(); return
                }
                android.net.Uri.parse(url)
            }
            android.content.Intent.ACTION_VIEW -> intent.data?.takeIf { !(it.scheme == "bullarr" && it.host == "auth") } ?: return
            else -> return
        }
        val vm = androidx.lifecycle.ViewModelProvider(this)[io.github.gwenvador.bullarr.ui.AppViewModel::class.java]
        if (vm.api == null) {
            android.widget.Toast.makeText(this, "Connectez-vous d'abord à votre serveur Bullarr", android.widget.Toast.LENGTH_LONG).show(); return
        }
        vm.openWebLink(uri)?.let { android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_LONG).show() }
        intent.action = null; intent.data = null
    }

    /** Retour du SSO par navigateur : bullarr://auth?code=… */
    private fun handleAuthIntent(intent: android.content.Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "bullarr" || data.host != "auth") return
        val vm = androidx.lifecycle.ViewModelProvider(this)[io.github.gwenvador.bullarr.ui.AppViewModel::class.java]
        val code = data.getQueryParameter("code")
        if (code.isNullOrBlank()) vm.ssoError = data.getQueryParameter("error") ?: "Le serveur n'a renvoyé aucun code de connexion."
        else vm.completeSso(code)
        intent.data = null
    }
}

@Composable
private fun BullarrApp(vm: AppViewModel = viewModel()) {
    val snackbar = remember { SnackbarHostState() }
    SideEffect { vm.downloads.snackbar = snackbar }

    if (vm.api == null) {
        // Non connecté : seulement la connexion et les albums déjà copiés sur le téléphone.
        var tab by rememberSaveable { mutableIntStateOf(0) }
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                bottomBar = {
                    NavigationBar {
                        NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.AutoMirrored.Outlined.Login, contentDescription = null) }, label = { Text("Connexion", fontSize = 11.sp) })
                        NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Outlined.DownloadForOffline, contentDescription = null) }, label = { Text("Hors ligne", fontSize = 11.sp) })
                    }
                },
            ) { pad ->
                Box(Modifier.fillMaxSize().padding(pad)) {
                    if (tab == 0) LoginScreen(vm, firstRun = true, onSaved = { vm.section = Section.Library }) else OfflineScreen(vm)
                }
            }
            vm.reading?.let { target -> ReaderScreen(vm, target, onClose = { vm.reading = null; vm.progressVersion++ }) }
        }
        return
    }

    val openSeries: (Int, String) -> Unit = { id, title -> vm.openSeriesById(id, title) }
    androidx.compose.runtime.LaunchedEffect(vm.api, vm.offlineMode) {
        if (!vm.offlineMode) {
            vm.loadMe()
            vm.syncDirtyReadingProgress()
        } else {
            // Hors ligne : rester sur Bibliothèque ou Réglages, fermer une série sans copie locale.
            if (vm.section !in vm.sections()) vm.section = Section.Library
            vm.subTab[Section.Library] = 0
            vm.openSeries?.let { s ->
                if (vm.offlineFirstCoverFile(s.id, s.title) == null) vm.openSeries = null
            }
            val cfgSubs = vm.subsOf(Section.Config)
            val curCfg = vm.subTab[Section.Config] ?: 0
            if (curCfg !in cfgSubs.indices) vm.subTab[Section.Config] = 0
        }
    }
    // Sonde du serveur : toutes les 15 s hors ligne (pour revenir vite en ligne), toutes les 60 s sinon.
    io.github.gwenvador.bullarr.ui.Polling(if (vm.offlineMode) 15_000 else 60_000, Pair(vm.api, vm.offlineMode)) { vm.probeServer() }
    BackHandler(enabled = vm.openSeries != null) { vm.openSeries = null }
    BackHandler(enabled = vm.openSeries == null && vm.section != Section.Library) { vm.section = Section.Library }
    BackHandler(enabled = vm.openSeries == null && vm.section == Section.Library && (vm.subTab[Section.Library] ?: 0) != 0) { vm.subTab[Section.Library] = 0 }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                androidx.compose.foundation.layout.Column {
                io.github.gwenvador.bullarr.ui.RunningActionsBanner()
                NavigationBar {
                    vm.sections().forEach { s ->
                        NavigationBarItem(
                            selected = vm.section == s,
                            onClick = { vm.openSeries = null; vm.section = s },
                            icon = {
                                androidx.compose.material3.BadgedBox(badge = {
                                    val n = if (s == Section.Tracking) vm.activityCount + vm.newsCount + vm.reviewCount + vm.requestCount else 0
                                    if (n > 0) androidx.compose.material3.Badge { Text(if (n > 99) "99+" else "$n") }
                                }) { Icon(s.icon, contentDescription = null) }
                            },
                            label = { Text(s.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp) },
                        )
                    }
                }
                }
            },
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                val series = vm.openSeries
                if (series != null) {
                    SeriesScreen(vm, series, onBack = { vm.openSeries = null }, onSearch = { ctx ->
                        vm.search.prefill(ctx)
                        vm.goToSearch()
                    })
                } else {
                    val section = vm.section
                    io.github.gwenvador.bullarr.ui.Polling(60_000, Pair(vm.api, vm.offlineMode)) {
                        if (!vm.offlineMode) vm.refreshBadges()
                    }
                    Column(Modifier.fillMaxSize()) {
                        val sub = vm.subTab[section] ?: 0
                        val subs = vm.subsOf(section)
                        if (subs.isNotEmpty()) {
                            PrimaryScrollableTabRow(selectedTabIndex = sub.coerceIn(0, subs.size - 1), edgePadding = 8.dp) {
                                subs.forEachIndexed { i, label ->
                                    Tab(selected = sub == i, modifier = Modifier.height(40.dp), onClick = { vm.subTab[section] = i; if (section == Section.Tracking && label == "Nouveautés") vm.markNewsSeen() }, text = {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(label, maxLines = 1)
                                            val n = if (section == Section.Tracking) when (label) {
                                                "Activité" -> vm.activityCount
                                                "Nouveautés" -> vm.newsCount; "Validation" -> vm.reviewCount + vm.requestCount; else -> 0
                                            } else 0
                                            if (n > 0) androidx.compose.material3.Badge { Text(if (n > 99) "99+" else "$n") }
                                        }
                                    })
                                }
                            }
                        }
                        Box(Modifier.fillMaxSize()) {
                            when (section) {
                                Section.Library -> if (sub == 0) LibraryScreen(vm) { vm.openSeries = it } else Column(Modifier.fillMaxSize()) {
                                    // Hors ligne, ouvert depuis le bouton de la bibliothèque : flèche retour + titre.
                                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(onClick = { vm.subTab[Section.Library] = 0 }) {
                                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Retour à la bibliothèque")
                                        }
                                        Text("Hors ligne", style = MaterialTheme.typography.titleMedium)
                                    }
                                    OfflineScreen(vm)
                                }
                                Section.Search -> SearchScreen(vm)
                                Section.Requests -> io.github.gwenvador.bullarr.ui.RequestsScreen(vm, openSeries)
                                Section.Tracking -> when (sub) {
                                    0 -> ActivityScreen(vm, snackbar)
                                    1 -> {
                                        androidx.compose.runtime.LaunchedEffect(Unit) { vm.markNewsSeen() }
                                        NewsScreen(vm, openSeries)
                                    }
                                    2 -> io.github.gwenvador.bullarr.ui.ValidationScreen(vm)
                                    else -> HistoryScreen(vm, openSeries)
                                }
                                Section.Actions -> when (sub) {
                                    0 -> EnrichScreen(vm, snackbar, openSeries)
                                    1 -> MonitorScreen(vm, snackbar, openSeries)
                                    2 -> VerificationScreen(vm, snackbar, openSeries)
                                    else -> io.github.gwenvador.bullarr.ui.UpscalingScreen(vm, snackbar, openSeries)
                                }
                                // Routage par nom : la liste des onglets dépend du rôle (voir AppViewModel.subsOf).
                                Section.Config -> when (subs.getOrNull(sub) ?: subs.last()) {
                                    "Indexeurs" -> ConfigScreen(vm, snackbar, INDEXERS)
                                    "Clients" -> ConfigScreen(vm, snackbar, CLIENTS)
                                    "Notifications" -> io.github.gwenvador.bullarr.ui.NotificationsScreen(vm, snackbar)
                                    "Imports" -> ConfigScreen(vm, snackbar, IMPORTS)
                                    "Recherche" -> ConfigScreen(vm, snackbar, SEARCH)
                                    "Surveillance" -> ConfigScreen(vm, snackbar, MONITOR)
                                    "Apparence" -> io.github.gwenvador.bullarr.ui.AppearanceScreen()
                                    "Upscaling" -> io.github.gwenvador.bullarr.ui.ReaderSettingsScreen(vm)
                                    "Connexion" -> ConfigScreen(vm, snackbar, ACCESS)
                                    "Intégrations" -> ConfigScreen(vm, snackbar, INTEGRATIONS)
                                    "Utilisateurs" -> io.github.gwenvador.bullarr.ui.UsersScreen(vm)
                                    "IA" -> io.github.gwenvador.bullarr.ui.AiSettingsScreen(vm, snackbar)
                                    "Web" -> WebSettingsScreen(vm)
                                    "Profil" -> io.github.gwenvador.bullarr.ui.ProfileScreen(vm)
                                    else -> io.github.gwenvador.bullarr.ui.AboutScreen(vm)
                                }
                            }
                        }
                    }
                }
            }
        }
        DownloadDialogs(vm.downloads)
        // Lecteur : plein écran par-dessus l'app, qui garde son état dessous.
        vm.reading?.let { target -> ReaderScreen(vm, target, onClose = { vm.reading = null; vm.progressVersion++ }) }
    }
}
