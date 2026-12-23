package com.Lia.assistant.ui.screens.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky

/**
 * Single entry point for model, voice and official-resource libraries.
 * The specialized screens remain the owners of import/download/runtime actions.
 */
@Composable
fun LibraryScreen(navController: NavController) {
    val colors = LocalNovaColors.current

    Column(
        Modifier.fillMaxSize().nightSky().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = "श्रद्धा AI लाइब्रेरी", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "वापस", tint = colors.textPrimary)
            }
        })

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("मॉडल और वॉइस लाइब्रेरी", color = colors.accent)
                Text(
                    "यहाँ से ऑन-डिवाइस AI मॉडल, भाषा पहचान, Shraddha voice packs और आधिकारिक लाइब्रेरी प्रबंधित करें। डाउनलोड/इम्पोर्ट संबंधित स्क्रीन पर स्पष्ट user action से ही होगा।",
                    color = colors.textSecondary,
                    fontSize = 12.sp
                )
            }
        }

        LibraryEntry(
            title = "ऑफ़लाइन भाषा पहचान (ASR)",
            detail = "Hindi, Marathi और Sanskrit के checksum-verified IndicConformer मॉडल। मॉडल डाउनलोड, स्थिति और offline microphone नियंत्रण Voice स्क्रीन में हैं। Pawari अभी community data और native-speaker validation के बिना उपलब्ध नहीं है।",
            action = "ASR मॉडल खोलें",
            onClick = { navController.navigate("voice") }
        )

        LibraryEntry(
            title = "Shraddha Voice Packs (TTS)",
            detail = "Hindi, English, Marathi और Sanskrit के स्थानीय Piper/VITS voice packs इम्पोर्ट और preview करें। प्रत्येक भाषा की वास्तविक उपलब्धता installed pack और उसके manifest verification पर निर्भर है।",
            action = "Voice Library खोलें",
            onClick = { navController.navigate("voice") },
            secondaryAction = "लाइसेंस और स्रोत देखें",
            onSecondaryClick = { navController.navigate("plugins") }
        )

        LibraryEntry(
            title = "ऑफ़लाइन AI / LLM मॉडल",
            detail = "संगत LiteRT-LM .litertlm फ़ाइल इम्पोर्ट करें, device RAM/storage की शुरुआती जाँच करें और लोकल inference चलाएँ। मॉडल फ़ाइल APK में bundled नहीं है।",
            action = "ऑफ़लाइन AI मॉडल खोलें",
            onClick = { navController.navigate("offline_model") }
        )

        LibraryEntry(
            title = "आधिकारिक लाइब्रेरी और प्लगइन स्रोत",
            detail = "Publisher की official documentation/release pages, allowlisted downloads और download history। बाहरी APK, JAR, DEX या script अपने-आप install/execute नहीं होते।",
            action = "आधिकारिक लाइब्रेरी खोलें",
            onClick = { navController.navigate("plugins") }
        )

        LibraryEntry(
            title = "ऑफ़लाइन अनुवाद मॉडल",
            detail = "English built-in pivot है; Hindi और Marathi के ML Kit मॉडल user द्वारा डाउनलोड किए जा सकते हैं। यह सुविधा Sanskrit या Pawari translation support का दावा नहीं करती।",
            action = "अनुवाद मॉडल खोलें",
            onClick = { navController.navigate("offline_translation") }
        )

        Text(
            "सुरक्षा: किसी मॉडल को तभी Ready माना जाएगा जब संबंधित runtime उसकी integrity और आवश्यक files सत्यापित करे। केवल catalog में नाम दिखना installation या quality validation का प्रमाण नहीं है।",
            color = colors.textSecondary,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun LibraryEntry(
    title: String,
    detail: String,
    action: String,
    onClick: () -> Unit,
    secondaryAction: String? = null,
    onSecondaryClick: (() -> Unit)? = null
) {
    val colors = LocalNovaColors.current
    NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = colors.textPrimary)
            Text(detail, color = colors.textSecondary, fontSize = 12.sp)
            NovaButton(
                text = action,
                onClick = onClick,
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.PRIMARY
            )
            if (secondaryAction != null && onSecondaryClick != null) {
                NovaButton(
                    text = secondaryAction,
                    onClick = onSecondaryClick,
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
            }
        }
    }
}
