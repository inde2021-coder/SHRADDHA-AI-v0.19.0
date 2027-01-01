package com.Lia.assistant.ui.screens.brain

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun PeopleMemoryScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val scope = rememberCoroutineScope()
    val store = remember(context) { PersonMemoryStore(context.applicationContext) }
    var name by remember { mutableStateOf("") }
    var relationship by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(false) }
    var allowOnlineAiContext by remember { mutableStateOf(false) }
    var people by remember { mutableStateOf(emptyList<PersonMemoryStore.Person>()) }
    var status by remember { mutableStateOf("लोगों की मेमोरी इस डिवाइस पर एन्क्रिप्टेड रहती है और इसके लिए स्पष्ट अनुमति आवश्यक है।") }
    var busy by remember { mutableStateOf(false) }

    fun refresh() {
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { store.list() }
            result.onSuccess {
                people = it
                status = if (it.isEmpty()) "अभी तक किसी व्यक्ति की जानकारी सेव नहीं है।" else "${it.size} सहमति वाले रिकॉर्ड सुरक्षित रूप से सेव हैं।"
            }.onFailure { status = it.message ?: "लोगों की मेमोरी पढ़ी नहीं जा सकी।" }
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        refresh()
        val sharing = withContext(Dispatchers.IO) { store.isOnlineAiContextAllowed() }
        sharing.onSuccess { allowOnlineAiContext = it }
            .onFailure { status = it.message ?: "AI के साथ साझा करने की अनुमति पढ़ी नहीं जा सकी।" }
    }

    Column(
        Modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = "लोगों की मेमोरी", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
            }
        })

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (isEnglishUi) "Personal notes with consent" else "सहमति से व्यक्तिगत नोट्स", color = colors.accent)
                Text(
                    if (isEnglishUi) "Save only information this person or their authorized guardian has permitted you to share. This feature does not recognize faces, match voices, or record people automatically." else "केवल वही जानकारी सेव करें जिसे इस व्यक्ति या उसके अधिकृत अभिभावक ने साझा करने की अनुमति दी है। यह सुविधा चेहरा नहीं पहचानती, आवाज़ों का मिलान नहीं करती और लोगों की रिकॉर्डिंग अपने-आप नहीं करती।",
                    color = colors.textSecondary
                )
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(100) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(if (isEnglishUi) "Person’s name" else "व्यक्ति का नाम") }, singleLine = true
                )
                OutlinedTextField(
                    value = relationship, onValueChange = { relationship = it.take(60) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(if (isEnglishUi) "Relationship (optional)" else "रिश्ता (वैकल्पिक)") }, singleLine = true
                )
                OutlinedTextField(
                    value = notes, onValueChange = { notes = it.take(1000) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(if (isEnglishUi) "Enter relevant notes…" else "ज़रूरी नोट्स लिखें…") }, minLines = 3, maxLines = 5
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consent, onCheckedChange = { consent = it }, enabled = !busy)
                    Text(if (isEnglishUi) "I have this person’s permission (or guardian approval)." else "मेरे पास इस व्यक्ति की अनुमति (या अभिभावक की स्वीकृति) है।", color = colors.textSecondary, modifier = Modifier.weight(1f))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = allowOnlineAiContext, onCheckedChange = { enabled ->
                        if (busy) return@Checkbox
                        busy = true
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) { store.setOnlineAiContextConsent(enabled) }
                            saved.onSuccess {
                                allowOnlineAiContext = enabled
                                status = if (enabled) "ऑनलाइन AI आपके वॉइस सेशन के दौरान इन नोट्स का उपयोग कर सकता है।" else "People Memory डिवाइस पर ही रहेगी और ऑनलाइन AI को नहीं भेजी जाएगी।"
                            }.onFailure { status = it.message ?: "AI के साथ साझा करने की अनुमति सेव नहीं हो सकी।" }
                            busy = false
                        }
                    }, enabled = !busy)
                    Text(if (isEnglishUi) "Each saved person (or guardian) must separately consent before their notes are shared with online AI." else "हर सेव किए गए व्यक्ति (या अभिभावक) से उनके नोट्स ऑनलाइन AI के साथ साझा करने की अलग अनुमति है।", color = colors.textSecondary, modifier = Modifier.weight(1f))
                }
                Text(if (isEnglishUi) "Sharing is off by default. Adding or changing a person keeps sharing disabled until everyone’s consent is checked again." else "डिफ़ॉल्ट रूप से बंद। किसी व्यक्ति को जोड़ने या बदलने पर सभी की अनुमति दोबारा जाँचने तक शेयरिंग बंद रहेगी।", color = colors.textSecondary, lineHeight = 18.sp)
                NovaButton(
                    text = if (busy) { if (isEnglishUi) "Saving…" else "सेव हो रहा है…" } else { if (isEnglishUi) "Save with consent" else "सहमति के साथ सेव करें" },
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
                                    "व्यक्ति की जानकारी सेव हुई। ऑनलाइन AI के साथ साझा करने की अनुमति में बदलाव नहीं हुआ।"
                                } else {
                                    "व्यक्ति की जानकारी डिवाइस की एन्क्रिप्टेड स्टोरेज में सेव हुई। ऑनलाइन AI शेयरिंग से पहले सभी व्यक्तियों की अनुमति फिर जाँचें।"
                                }
                            }.onFailure { status = it.message ?: "इस व्यक्ति की जानकारी सेव नहीं हो सकी।" }
                            busy = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(status, color = colors.textSecondary, lineHeight = 19.sp)
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (isEnglishUi) "Saved people" else "सेव किए गए लोग", color = colors.accent)
                if (people.isEmpty()) {
                    Text(if (isEnglishUi) "Your saved people will appear here." else "आपके सेव किए गए लोग यहाँ दिखाई देंगे।", color = colors.textSecondary)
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
                            if (person.notes.isNotBlank()) Text(
                                person.notes, color = colors.textSecondary,
                                maxLines = 3, overflow = TextOverflow.Ellipsis
                            )
                            Text("सहमति दर्ज • ${java.text.DateFormat.getDateInstance().format(java.util.Date(person.consentedAt))}", color = colors.textSecondary)
                        }
                        IconButton(onClick = {
                            if (busy) return@IconButton
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { store.delete(person.id) }
                                result.onSuccess {
                                    people = withContext(Dispatchers.IO) { store.list().getOrThrow() }
                                    status = "इस डिवाइस से व्यक्ति की जानकारी हटा दी गई।"
                                }.onFailure { status = it.message ?: "इस व्यक्ति की जानकारी हटाई नहीं जा सकी।" }
                                busy = false
                            }
                        }, enabled = !busy) {
                            Icon(Icons.Default.Delete, contentDescription = if (isEnglishUi) "Remove person" else "व्यक्ति हटाएँ", tint = colors.error)
                        }
                    }
                }
                NovaButton(text = if (isEnglishUi) "Refresh" else "रिफ़्रेश करें", onClick = { refresh() }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            }
        }
    }
}
