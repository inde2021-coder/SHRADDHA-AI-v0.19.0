package com.Lia.assistant.ui.screens.brain

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.brain.PersonMemoryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PeopleMemoryScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { PersonMemoryStore(context.applicationContext) }
    var name by remember { mutableStateOf("") }
    var relationship by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(false) }
    var allowOnlineAiContext by remember { mutableStateOf(false) }
    var people by remember { mutableStateOf(emptyList<PersonMemoryStore.Person>()) }
    var status by remember { mutableStateOf("People Memory is encrypted on this device and requires explicit permission.") }
    var busy by remember { mutableStateOf(false) }

    fun refresh() {
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { store.list() }
            result.onSuccess {
                people = it
                status = if (it.isEmpty()) "No people saved yet." else "${it.size} consented record(s) stored securely."
            }.onFailure { status = it.message ?: "Could not read People Memory." }
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        refresh()
        val sharing = withContext(Dispatchers.IO) { store.isOnlineAiContextAllowed() }
        sharing.onSuccess { allowOnlineAiContext = it }
            .onFailure { status = it.message ?: "Could not read AI-sharing permission." }
    }

    Column(
        Modifier.fillMaxSize().nightSky().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = "PEOPLE MEMORY", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.textPrimary)
            }
        })

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("CONSENT-BASED PERSONAL NOTES", color = colors.accent)
                Text(
                    "Save only details this person (or their authorized guardian) has agreed to share. This feature does not identify faces, match voices or record people automatically.",
                    color = colors.textSecondary
                )
                OutlinedTextField(value = name, onValueChange = { name = it.take(100) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Person name") }, singleLine = true)
                OutlinedTextField(value = relationship, onValueChange = { relationship = it.take(60) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Relationship (optional)") }, singleLine = true)
                OutlinedTextField(value = notes, onValueChange = { notes = it.take(1000) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Notes (optional)") }, minLines = 3)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consent, onCheckedChange = { consent = it }, enabled = !busy)
                    Text("I have this person's permission (or guardian authorization).", color = colors.textSecondary)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = allowOnlineAiContext, onCheckedChange = { enabled ->
                        if (busy) return@Checkbox
                        busy = true
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) { store.setOnlineAiContextConsent(enabled) }
                            saved.onSuccess {
                                allowOnlineAiContext = enabled
                                status = if (enabled) "Online AI may use these notes during your voice sessions." else "People Memory stays local and is not added to online AI prompts."
                            }.onFailure { status = it.message ?: "Could not save AI-sharing permission." }
                            busy = false
                        }
                    }, enabled = !busy)
                    Text("I have separate permission from every saved person (or guardian) to share their notes with online AI.", color = colors.textSecondary)
                }
                Text("Off by default. Adding or editing a person turns sharing off again until you review permission for everyone.", color = colors.textSecondary)
                NovaButton(
                    text = if (busy) "SAVING…" else "SAVE WITH CONSENT",
                    enabled = !busy && consent && name.isNotBlank(),
                    onClick = {
                        if (busy) return@NovaButton
                        busy = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                store.save(name, relationship, notes, explicitConsent = consent)
                            }
                            result.onSuccess {
                                name = ""; relationship = ""; notes = ""; consent = false
                                people = withContext(Dispatchers.IO) { store.list().getOrThrow() }
                                allowOnlineAiContext = withContext(Dispatchers.IO) {
                                    store.isOnlineAiContextAllowed().getOrDefault(false)
                                }
                                status = if (allowOnlineAiContext) {
                                    "Person saved. Online AI sharing permission is unchanged."
                                } else {
                                    "Person saved in encrypted device storage. Review all-person permission again before online AI sharing."
                                }
                            }.onFailure { status = it.message ?: "Could not save this person." }
                            busy = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(status, color = colors.textSecondary)
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("SAVED PEOPLE", color = colors.accent)
                if (people.isEmpty()) {
                    Text("Your saved people will appear here.", color = colors.textSecondary)
                }
                people.forEach { person ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(person.name, color = colors.textPrimary)
                            if (person.relationship.isNotBlank()) Text(person.relationship, color = colors.textSecondary)
                            if (person.notes.isNotBlank()) Text(person.notes, color = colors.textSecondary)
                            Text("Consent recorded • ${java.text.DateFormat.getDateInstance().format(java.util.Date(person.consentedAt))}", color = colors.textSecondary)
                        }
                        IconButton(onClick = {
                            if (busy) return@IconButton
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { store.delete(person.id) }
                                result.onSuccess {
                                    people = withContext(Dispatchers.IO) { store.list().getOrThrow() }
                                    status = "Person deleted from this device."
                                }.onFailure { status = it.message ?: "Could not delete this person." }
                                busy = false
                            }
                        }, enabled = !busy) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete person", tint = colors.error)
                        }
                    }
                }
                NovaButton(text = "REFRESH", onClick = { refresh() }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            }
        }
    }
}
