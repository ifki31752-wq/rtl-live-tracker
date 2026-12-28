package mv.rtltracker.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import mv.rtltracker.core.Islands
import mv.rtltracker.data.Notifier

const val DISCLAIMER =
    "This is an independent, non-commercial public transport information application. It is not an " +
        "official application of RTL, MTCC or the Government of Maldives unless explicitly authorized.\n\n" +
        "Bus positions, schedules and estimated arrival times may be delayed, inaccurate or unavailable " +
        "due to GPS, network or third-party service interruptions.\n\n" +
        "Users should verify important transport information through official sources.\n\n" +
        "The application does not operate public buses or control transport services."

val LEGAL_DOCS = listOf(
    "privacy" to "Privacy Policy",
    "terms" to "Terms and Conditions",
    "location" to "Location Data Policy",
    "analytics" to "Cookie and Analytics Policy",
    "retention" to "Data Retention Policy",
    "community" to "Community Guidelines",
    "acceptable-use" to "Acceptable Use Policy",
    "security" to "Security and Data Breach Policy",
    "third-parties" to "Third-Party Services",
    "copyright" to "Copyright and Attribution",
)

@Composable
private fun Field(value: String, label: String, password: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else KeyboardType.Email),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
fun AuthScreen(account: AccountViewModel, state: AccountState, onDone: () -> Unit, onLegal: (String) -> Unit) {
    var mode by rememberSaveable { mutableStateOf("in") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var accepted by rememberSaveable { mutableStateOf(false) } // never preselected

    LaunchedEffect(state.email) { if (state.email != null) onDone() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Dhoni Maldives", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Text(
            when (mode) { "up" -> "Create an account"; "reset" -> "Reset your password"; else -> "Sign in" },
            style = MaterialTheme.typography.titleLarge,
        )
        if (!state.configured) {
            Text("Accounts aren't switched on in this build yet. Everything else works without one.", color = Warning)
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Field(email, "Email") { email = it }
        if (mode == "reset" && state.resetSent) Field(code, "Code from the email") { code = it }
        if (mode != "reset" || state.resetSent) {
            Field(password, if (mode == "reset") "New password" else "Password", password = true) { password = it }
        }
        if (mode == "up") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(accepted, { accepted = it })
                Text("I accept the Terms and the Privacy Policy")
            }
            Row {
                TextButton(onClick = { onLegal("terms") }) { Text("Read Terms") }
                TextButton(onClick = { onLegal("privacy") }) { Text("Read Privacy Policy") }
            }
            Text("Use at least 8 characters.", style = MaterialTheme.typography.bodySmall)
        }
        state.message?.let { Text(it, color = Warning) }

        val ready = state.configured && !state.busy && email.contains("@") && when (mode) {
            "up" -> accepted && password.length >= 8
            "reset" -> !state.resetSent || (code.isNotBlank() && password.length >= 8)
            else -> password.isNotEmpty()
        }
        Button(
            onClick = {
                when {
                    mode == "up" -> account.signUp(email, password)
                    mode == "in" -> account.signIn(email, password)
                    state.resetSent -> account.finishReset(email, code, password)
                    else -> account.requestReset(email)
                }
            },
            enabled = ready,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                when {
                    mode == "up" -> "Create account"
                    mode == "in" -> "Sign in"
                    state.resetSent -> "Change password"
                    else -> "Email me a code"
                },
            )
        }
        Row {
            TextButton(onClick = { mode = if (mode == "in") "up" else "in"; account.clearMessage() }) {
                Text(if (mode == "in") "Create account" else "I have an account")
            }
            if (mode == "in") TextButton(onClick = { mode = "reset"; account.clearMessage() }) { Text("Forgot password") }
        }
        OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Continue without an account") }
        Text(DISCLAIMER, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun MoreScreen(
    state: UiState,
    vm: TransitViewModel,
    accountState: AccountState,
    account: AccountViewModel,
    community: CommunityViewModel,
    onSignIn: () -> Unit,
    onLegal: (String) -> Unit,
    onMessages: () -> Unit,
    islandState: IslandState,
    islands: IslandViewModel,
) {
    val context = LocalContext.current
    var deleting by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    val locate = rememberLocateAction(vm, moveMap = false)
    var collected by remember { mutableStateOf(false) }

    fun notifications(on: Boolean) {
        vm.setNotifications(on)
        community.recordChoice("notifications", on)
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) notifications(true) else vm.showMessage("Notifications are off. You can allow them in Android settings.")
    }

    LaunchedEffect(accountState.export) {
        accountState.export?.let {
            val favourites = "favourite routes: ${state.favouriteRoutes}, favourite stops: ${state.favouriteStops}"
            share(context, "$it\nOn this phone only - $favourites")
            account.exportShared()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ProfileHeader(accountState.email, islandState, state.favouriteRoutes.size + state.favouriteStops.size)
        Passport(islandState)
        if (accountState.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        accountState.message?.let { Text(it, color = Warning, modifier = Modifier.padding(16.dp)) }

        SectionTitle("Account")
        val email = accountState.email
        if (email == null) {
            ListItem(
                headlineContent = { Text("Not signed in") },
                supportingContent = { Text("An account is optional.") },
                trailingContent = { Button(onClick = onSignIn) { Text("Sign in") } },
            )
        } else {
            ListItem(headlineContent = { Text(email) }, supportingContent = { Text("Signed in") })
            if (state.messagingAllowed) {
                ListItem(headlineContent = { Text("Messages") }, modifier = Modifier.clickable(onClick = onMessages))
            } else {
                ListItem(headlineContent = { Text("Messages") }, supportingContent = { Text("Switched off by the administrator.") })
            }
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton(onClick = account::export) { Text("Export my data") }
                TextButton(onClick = account::signOut) { Text("Sign out") }
                TextButton(onClick = { deleting = true }) { Text("Delete account", color = Warning) }
            }
        }

        SectionTitle("Privacy settings")
        ListItem(
            headlineContent = { Text("Location") },
            supportingContent = {
                Text(
                    "Off until you press a location button. One fix at a time, kept in memory, never uploaded." +
                        if (state.userLocation != null) " A position is currently held." else "",
                )
            },
        )
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = locate) { Text("Use once") }
            TextButton(onClick = vm::forgetLocation, enabled = state.userLocation != null) { Text("Forget") }
            TextButton(onClick = { openAppSettings(context) }) { Text("Android permissions") }
        }
        ListItem(
            headlineContent = { Text("Anonymous usage counts") },
            supportingContent = {
                Text(
                    if (state.analyticsAvailable) "Optional. Which screens and errors happen, with no account or device ID. No ads."
                    else "Not available in this build. Nothing is collected. No ads.",
                )
            },
            trailingContent = {
                Switch(
                    state.analyticsOn && state.analyticsAvailable,
                    { vm.setAnalytics(it); community.recordChoice("analytics", it) },
                    enabled = state.analyticsAvailable,
                )
            },
        )
        ListItem(
            headlineContent = { Text("Stop alert notifications") },
            supportingContent = { Text("Sent by the app while it is open. There is no push service.") },
            trailingContent = {
                Switch(state.notificationsOn && Notifier.allowed(context), { on ->
                    if (on && !Notifier.allowed(context) && Build.VERSION.SDK_INT >= 33) {
                        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        notifications(on)
                    }
                })
            },
        )
        TextButton(onClick = { collected = true }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("What is collected about me") }
        TextButton(onClick = { vm.clearLocalData(); islands.clear() }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Clear favourites and saved choices") }

        SectionTitle("Data sources")
        ListItem(
            headlineContent = { Text("RTL bus data") },
            supportingContent = { Text(if (state.busesAllowed) "Used without written MTCC permission so far." else "Switched off by the administrator.") },
            trailingContent = { Switch(state.busesEnabled, { vm.setBusesEnabled(it) }, enabled = state.busesAllowed) },
        )
        ListItem(
            headlineContent = { Text("Flight data (adsb.lol)") },
            supportingContent = { Text(if (state.flightsAllowed) "Community receivers, open data (ODbL)." else "Switched off by the administrator.") },
            trailingContent = { Switch(state.flightsEnabled, { vm.setFlightsEnabled(it) }, enabled = state.flightsAllowed) },
        )

        SectionTitle("Legal")
        for ((id, title) in LEGAL_DOCS) {
            ListItem(headlineContent = { Text(title) }, modifier = Modifier.clickable { onLegal(id) })
        }
        Text(DISCLAIMER, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
    }

    if (collected) {
        AlertDialog(
            onDismissRequest = { collected = false },
            title = { Text("What is collected") },
            text = {
                Text(
                    "On this phone: favourites, settings and cached timetables.\n\n" +
                        "With an account, on the server: email, hashed password, consent choices, public name, " +
                        "messages, blocks and reports.\n\n" +
                        "If you switch on usage counts: daily totals that are not linked to you.\n\n" +
                        "Your location is not uploaded. The server and map providers see your IP address.",
                )
            },
            confirmButton = { TextButton(onClick = { collected = false }) { Text("Close") } },
        )
    }

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false; password = "" },
            title = { Text("Delete account?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This removes your account, consent records, name, messages and blocks. It can't be undone. Reports about misuse are kept up to 90 days without your account link, and provider backups may remain until they expire.")
                    Field(password, "Your password", password = true) { password = it }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { account.deleteAccount(password); deleting = false; password = "" },
                    enabled = password.isNotEmpty(),
                ) { Text("Delete", color = Warning) }
            },
            dismissButton = { TextButton(onClick = { deleting = false; password = "" }) { Text("Cancel") } },
        )
    }
}

@Composable
fun LegalScreen(id: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val text = remember(id) {
        runCatching { context.assets.open("legal/$id.txt").bufferedReader().use { it.readText() } }
            .getOrDefault("This document could not be loaded.")
    }
    Column(Modifier.fillMaxSize()) {
        Header(LEGAL_DOCS.firstOrNull { it.first == id }?.second ?: "Legal", onBack)
        Text(text, Modifier.verticalScroll(rememberScrollState()).padding(16.dp))
    }
}

@Composable
private fun ProfileHeader(email: String?, islands: IslandState, favourites: Int) {
    WaveHeader(email?.substringBefore('@') ?: "Guest traveller", Islands.rank(islands.visited.size)) {
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Teal, Coral))),
                contentAlignment = Alignment.Center,
            ) { Text((email ?: "D").take(1).uppercase(), style = MaterialTheme.typography.headlineMedium, color = DeepSea) }
            for ((value, label) in listOf(islands.visited.size to "visited", islands.saved.size to "saved", favourites to "favourites")) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$value", style = MaterialTheme.typography.titleLarge)
                    Text(label, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** Progress by atoll, kept on this phone only. */
@Composable
private fun Passport(islands: IslandState) {
    if (islands.visited.isEmpty()) {
        Text("Mark islands as visited to fill your island passport.", Modifier.padding(16.dp))
        return
    }
    SectionTitle("Island passport")
    val byAtoll = islands.islands.filter { it.atoll.isNotEmpty() }.groupBy { it.atoll }
    for ((atoll, all) in byAtoll.entries.sortedBy { it.key }) {
        val done = all.count { it.id in islands.visited }
        if (done == 0) continue
        val progress by animateFloatAsState(done.toFloat() / all.size, tween(900), label = "atoll")
        Column(Modifier.padding(16.dp, 4.dp)) {
            Text("$atoll · $done of ${all.size}")
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
    }
}
