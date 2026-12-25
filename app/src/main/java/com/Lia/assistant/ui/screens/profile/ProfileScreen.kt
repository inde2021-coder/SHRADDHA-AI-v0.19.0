package com.Lia.assistant.ui.screens.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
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

@Composable
fun ProfileScreen(
    navController: NavController,
    appState: NovaAppState,
    modifier: Modifier = Modifier
) {
    val colors = LocalNovaColors.current
    val context = LocalContext.current
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val avatarWidth = (screenWidth * 0.48f).coerceIn(156.dp, 190.dp)
    val avatarHeight = avatarWidth * 1.25f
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
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "वापस", tint = colors.textPrimary)
            }
            Text("$assistantName प्रोफ़ाइल", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }

        Spacer(modifier = Modifier.height(16.dp))

        Box(
            modifier = Modifier.align(Alignment.CenterHorizontally).size(width = avatarWidth, height = avatarHeight)
                .clip(RoundedCornerShape(24.dp)).background(colors.accentGlow),
            contentAlignment = Alignment.Center
        ) {
            AssistantAvatarMedia(
                uri = appState.assistantAvatarUri,
                fallbackRes = R.drawable.shraddha_ai_avatar,
                contentDescription = "$assistantName अवतार",
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp))
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            "${assistantName.uppercase()} अवतार",
            color = colors.accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        Spacer(modifier = Modifier.height(8.dp))
        NovaButton(text = "अवतार बदलें (इमेज / GIF / वीडियो)", onClick = { avatarPicker.launch(arrayOf("image/*", "video/*")) }, modifier = Modifier.fillMaxWidth())
        NovaButton(
            text = "$assistantName की डिफ़ॉल्ट इमेज इस्तेमाल करें",
            onClick = { appState.applyAssistantAvatar(context, null) },
            modifier = Modifier.fillMaxWidth(),
            type = NovaButtonType.TEXT
        )

        Spacer(modifier = Modifier.height(18.dp))
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column {
                Text("आपका डिस्प्ले नाम", fontSize = 14.sp, color = colors.textSecondary)
                Spacer(modifier = Modifier.height(8.dp))
                NovaTextField(value = nameInput, onValueChange = { nameInput = it }, placeholder = "अपना नाम लिखें")
                Spacer(modifier = Modifier.height(12.dp))
                NovaButton(text = "नाम सेव करें", onClick = { appState.applyUserName(context, nameInput) })
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        AccessKeySection()
    }
}
