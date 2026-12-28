package mv.rtltracker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import mv.rtltracker.core.Community

@Composable
private fun Polling(community: CommunityViewModel) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { community.poll() } }
}

@Composable
private fun Status(state: CommunityState) {
    if (state.busy || !state.loaded) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.notice?.let { Text(it, color = Warning, modifier = Modifier.padding(16.dp)) }
}

@Composable
fun MessagesScreen(
    community: CommunityViewModel,
    state: CommunityState,
    signedIn: Boolean,
    onBack: () -> Unit,
    onChat: (String) -> Unit,
    onLegal: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var accepted by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding()) {
        Header("Messages", onBack)
        if (!signedIn) {
            Text("Sign in to send messages.", Modifier.padding(16.dp))
            return@Column
        }
        Polling(community)
        Status(state)
        if (!state.loaded) return@Column
        val cleaned = Community.cleanHandle(name)
        if (state.handle == null) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Choose a public name. Others need it to message you; your email stays private.")
                OutlinedTextField(name, { name = it }, label = { Text("Name (a-z, 0-9, _)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(accepted, { accepted = it })
                    Text("I will follow the Community Guidelines")
                }
                TextButton(onClick = { onLegal("community") }) { Text("Read the guidelines") }
                Button(onClick = { community.setHandle(cleaned) }, enabled = accepted && Community.validHandle(cleaned) && !state.busy) {
                    Text("Save name")
                }
            }
            return@Column
        }
        Text(
            "You are @${state.handle}. Messages are encrypted in transit, not end-to-end.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(name, { name = it }, label = { Text("Message someone by name") }, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = { onChat(cleaned) }, enabled = Community.validHandle(cleaned) && cleaned != state.handle) { Text("Open") }
        }
        LazyColumn {
            val conversations = Community.conversations(state.messages)
            if (conversations.isEmpty()) item { Text("No messages yet.", Modifier.padding(16.dp)) }
            items(conversations, key = { it.other }) {
                ListItem(
                    headlineContent = { Text("@${it.other}") },
                    supportingContent = { Text((if (it.mine) "You: " else "") + it.body, maxLines = 1) },
                    modifier = Modifier.clickable { onChat(it.other) },
                )
            }
            if (state.blocked.isNotEmpty()) item { SectionTitle("Blocked") }
            items(state.blocked, key = { "blocked-$it" }) {
                ListItem(
                    headlineContent = { Text("@$it") },
                    trailingContent = { TextButton(onClick = { community.block(it, false) }) { Text("Unblock") } },
                )
            }
        }
    }
}

@Composable
fun ChatScreen(community: CommunityViewModel, state: CommunityState, other: String, onBack: () -> Unit) {
    var draft by rememberSaveable { mutableStateOf("") }
    var reporting by remember { mutableStateOf<Long?>(null) } // message id, or 0 for the user
    var reason by remember { mutableStateOf("") }
    var seen by rememberSaveable { mutableStateOf(state.sent) }
    Polling(community)
    LaunchedEffect(state.sent) { if (state.sent != seen) { draft = ""; seen = state.sent } }

    Column(Modifier.fillMaxSize().imePadding()) {
        Header("@$other", onBack)
        Row {
            val blocked = other in state.blocked
            TextButton(onClick = { community.block(other, !blocked) }) { Text(if (blocked) "Unblock" else "Block") }
            TextButton(onClick = { reporting = 0L }) { Text("Report user", color = Warning) }
        }
        Status(state)
        LazyColumn(Modifier.weight(1f), reverseLayout = true) {
            items(state.messages.filter { it.other == other }, key = { it.id }) { message ->
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    contentAlignment = if (message.mine) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Surface(
                        color = if (message.mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.widthIn(max = 280.dp)
                            .then(if (message.mine) Modifier else Modifier.clickable { reporting = message.id }),
                    ) { Text(message.body, Modifier.padding(10.dp)) }
                }
            }
        }
        Text("Tap a received message to report it.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it.take(1000) }, label = { Text("Message") }, modifier = Modifier.weight(1f), maxLines = 4)
            TextButton(onClick = { community.send(other, draft) }, enabled = draft.isNotBlank() && !state.busy && state.handle != null) { Text("Send") }
        }
    }

    reporting?.let { target ->
        AlertDialog(
            onDismissRequest = { reporting = null; reason = "" },
            title = { Text(if (target == 0L) "Report @$other" else "Report message") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (target == 0L) "A moderator will see your reason." else "A moderator will see this one message and your reason.")
                    OutlinedTextField(reason, { reason = it.take(500) }, label = { Text("What is wrong?") })
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { community.report(other, target.takeIf { it != 0L }, reason); reporting = null; reason = "" },
                    enabled = reason.trim().length >= 3,
                ) { Text("Send report") }
            },
            dismissButton = { TextButton(onClick = { reporting = null; reason = "" }) { Text("Cancel") } },
        )
    }
}
