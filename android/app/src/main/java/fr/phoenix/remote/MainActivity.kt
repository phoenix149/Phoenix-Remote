package fr.phoenix.remote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

enum class Screen { REMOTE, PAIRING, JOURNAL }

class MainActivity : ComponentActivity() {

    private lateinit var profileStore: ProfileStore
    private lateinit var diagLog: DiagLog
    private lateinit var engine: RemoteEngine
    private lateinit var discovery: Discovery

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        profileStore = ProfileStore(this)
        diagLog = DiagLog(this)
        engine = RemoteEngine(diagLog, lifecycleScope, this)
        discovery = Discovery(this, diagLog)

        val profile = profileStore.load()
        diagLog.add(
            "Phoenix Remote 0.1.3 ouverte — profil « ${profile.displayName} », " +
                if (profile.paired) "appairé, reconnexion sans code" else "pas encore appairé",
        )
        if (profile.paired && profile.host != null) {
            engine.startControl(profile)
        }

        setContent {
            PhoenixTheme {
                AppRoot()
            }
        }
    }

    @Composable
    private fun AppRoot() {
        val scope = rememberCoroutineScope()
        var profile by remember { mutableStateOf(profileStore.load()) }
        var screen by remember {
            mutableStateOf(if (profile.paired) Screen.REMOTE else Screen.PAIRING)
        }
        val linkState by engine.state.collectAsState()
        var toast by remember { mutableStateOf<String?>(null) }
        var logLines by remember { mutableStateOf(diagLog.lines()) }

        LaunchedEffect(Unit) {
            diagLog.observe { lines -> runOnUiThread { logLines = lines } }
        }
        LaunchedEffect(toast) {
            if (toast != null) {
                kotlinx.coroutines.delay(3_500)
                toast = null
            }
        }

        fun onKey(key: RemoteKey) {
            val sent = engine.sendKey(key)
            if (!sent) toast = "Touche ${key.label} en attente de reconnexion…"
        }

        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(PhoenixColors.Panel, PhoenixColors.Bg, PhoenixColors.BgDeep),
                    ),
                )
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Column(Modifier.fillMaxSize()) {
                AppBar(onJournal = { screen = Screen.JOURNAL })
                Box(Modifier.weight(1f)) {
                    when (screen) {
                        Screen.REMOTE -> RemoteScreen(
                            profile = profile,
                            linkState = linkState,
                            onKey = ::onKey,
                            onPhoenixFlix = {
                                val sent = engine.launchPhoenixFlix()
                                toast = if (sent) {
                                    "PhoenixFlix : lancement demandé sur la box…"
                                } else {
                                    "PhoenixFlix en attente de reconnexion, aucun code à retaper…"
                                }
                            },
                            onPairing = { screen = Screen.PAIRING },
                        )
                        Screen.PAIRING -> PairingScreen(
                            profile = profile,
                            linkState = linkState,
                            discovery = discovery,
                            onStartPairing = { host ->
                                scope.launch {
                                    val error = engine.startPairing(profile, host) { migrated ->
                                        // Migration v2 d'un profil non appairé :
                                        // enregistrer tout de suite la génération
                                        // d'identité pour les reconnexions.
                                        profile = migrated
                                        profileStore.save(migrated)
                                    }
                                    if (error != null) toast = error
                                    else profile = profile.copy(host = host)
                                }
                            },
                            onSubmitCode = { code, onError ->
                                scope.launch {
                                    engine.submitPairingCode(profile, code)
                                        .onSuccess { result ->
                                            val paired = profile.copy(
                                                paired = true,
                                                serverFingerprint = result.serverFingerprint,
                                                serverName = result.serverName,
                                                tlsVariant = result.tlsVariant,
                                            )
                                            profile = paired
                                            profileStore.save(paired)
                                            diagLog.add("Profil enregistré : appairage permanent actif")
                                            toast = "Appairage permanent enregistré. Plus jamais de code."
                                            screen = Screen.REMOTE
                                            engine.startControl(paired)
                                        }
                                        .onFailure { onError(it.message ?: "Échec de l'appairage.") }
                                }
                            },
                            onCancelPairing = {
                                engine.cancelPairing()
                                if (profile.paired) {
                                    screen = Screen.REMOTE
                                    engine.startControl(profile)
                                }
                            },
                        )
                        Screen.JOURNAL -> JournalScreen(
                            lines = logLines,
                            profile = profile,
                            onCopy = { text ->
                                val clipboard = getSystemService(CLIPBOARD_SERVICE)
                                    as android.content.ClipboardManager
                                clipboard.setPrimaryClip(
                                    android.content.ClipData.newPlainText("Journal Phoenix Remote", text),
                                )
                                toast = "Journal expurgé copié."
                            },
                            onShare = { text ->
                                val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(android.content.Intent.EXTRA_SUBJECT, "Journal Phoenix Remote")
                                    putExtra(android.content.Intent.EXTRA_TEXT, text)
                                }
                                startActivity(android.content.Intent.createChooser(intent, "Partager le journal"))
                            },
                            onClearLog = { diagLog.clear() },
                            onSimulateDrop = {
                                engine.simulateDrop()
                                toast = "Coupure simulée : regarde la reconnexion sans code."
                                screen = Screen.REMOTE
                            },
                            onForgetPairing = {
                                engine.stopControl()
                                engine.cancelPairing()
                                Identity(
                                    this@MainActivity,
                                    profile.keyAlias,
                                    version = profile.identityVersion,
                                ).delete()
                                profileStore.clear()
                                profile = BoxProfile()
                                diagLog.add("Appairage oublié à la demande de l'utilisateur, identité du profil effacée")
                                toast = "Appairage oublié. Il faudra retaper un code pour réappairer."
                                screen = Screen.PAIRING
                            },
                        )
                    }
                }
                BottomNav(screen = screen, onSelect = { screen = it })
            }
            toast?.let { ToastBar(it) }
        }
    }
}
