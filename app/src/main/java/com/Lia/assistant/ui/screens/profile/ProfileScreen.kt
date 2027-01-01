package com.Lia.assistant.ui.screens.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import `in`.shraddha.ai.R
import com.Lia.assistant.data.NovaAppState
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.ui.components.AssistantAvatarMedia
import com.Lia.assistant.ui.components.AccessKeySection
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTextField
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun ProfileScreen(
    navController: NavController,
    appState: NovaAppState,
    modifier: Modifier = Modifier
) {
    val colors = LocalNovaColors.current
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val avatarSize = (screenWidth * 0.34f).coerceIn(104.dp, 132.dp)
    val assistantName = appState.assistantName.ifBlank { AssistantBrand.FULL_NAME }
    var nameInput by remember { mutableStateOf("") }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // The selected image remains usable for this session if the provider disallows persistence.
            }
            appState.applyAssistantAvatar(context, uri)
        }
    }

    Column(
        modifier = modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
            }
            Text(if (isEnglishUi) "$assistantName Profile" else "$assistantName प्रोफ़ाइल", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }

        Spacer(modifier = Modifier.height(24.dp))

        Box(
            modifier = Modifier.align(Alignment.CenterHorizontally).size(avatarSize)
                .clip(CircleShape).background(colors.accentGlow),
            contentAlignment = Alignment.Center
        ) {
            AssistantAvatarMedia(
                uri = appState.assistantAvatarUri,
                fallbackRes = R.drawable.shraddha_ai_hero,
                contentDescription = if (isEnglishUi) "$assistantName avatar" else "$assistantName अवतार",
                modifier = Modifier.fillMaxSize().clip(CircleShape)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            if (isEnglishUi) "${assistantName.uppercase()} AVATAR" else "${assistantName.uppercase()} अवतार",
            color = colors.accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        Spacer(modifier = Modifier.height(8.dp))
        NovaButton(text = if (isEnglishUi) "Change avatar (image / GIF / video)" else "अवतार बदलें (इमेज / GIF / वीडियो)", onClick = { avatarPicker.launch(arrayOf("image/*", "video/*")) }, modifier = Modifier.fillMaxWidth())
        NovaButton(
            text = if (isEnglishUi) "Use $assistantName's default image" else "$assistantName की डिफ़ॉल्ट इमेज इस्तेमाल करें",
            onClick = { appState.applyAssistantAvatar(context, null) },
            modifier = Modifier.fillMaxWidth(),
            type = NovaButtonType.TEXT
        )

        Spacer(modifier = Modifier.height(18.dp))
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column {
                Text(if (isEnglishUi) "Your display name" else "आपका डिस्प्ले नाम", fontSize = 13.sp, color = colors.textSecondary)
                Spacer(modifier = Modifier.height(8.dp))
                NovaTextField(value = nameInput, onValueChange = { nameInput = it }, placeholder = if (isEnglishUi) "Enter your name" else "अपना नाम लिखें")
                Spacer(modifier = Modifier.height(12.dp))
                NovaButton(text = if (isEnglishUi) "Save name" else "नाम सेव करें", onClick = { appState.applyUserName(context, nameInput) })
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        AccessKeySection()
    }
}
