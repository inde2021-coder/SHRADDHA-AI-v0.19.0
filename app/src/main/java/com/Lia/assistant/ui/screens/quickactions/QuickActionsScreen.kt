package com.Lia.assistant.ui.screens.quickactions
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Web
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.forge.ForgeController
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.operator.OperatorActivity
import `in`.shraddha.ai.learning.CurriculumLearningActivity
import androidx.compose.foundation.layout.navigationBarsPadding

private data class ActionItem(
    val title: String,
    val explanation: String,
    val icon: ImageVector,
    val action: () -> Unit
)

@Composable
fun QuickActionsScreen(navController: NavController, modifier: Modifier = Modifier) {
    val colors = LocalNovaColors.current
        val context = LocalContext.current
        val isEnglishUi = context.resources.configuration.locales[0].language == "en"
        val assistantName = NovaPreferences.getString(
            context, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.FULL_NAME
        ).trim().ifBlank { AssistantBrand.FULL_NAME }
        var showMore by remember { mutableStateOf(false) }

        // Offline voice models are bundled with the app; no separate pack screen is needed.
        val libraryActions = listOf(
            ActionItem(if (isEnglishUi) "AI libraries" else "AI लाइब्रेरी और डाउनलोड",
                if (isEnglishUi) "Browse official libraries and download files safely" else "आधिकारिक लाइब्रेरी देखें और सुरक्षित तरीके से फ़ाइल डाउनलोड करें",
                Icons.Default.Security) {
                navController.navigate("plugins")
            }
        )
        val mainActions = listOf(
            ActionItem(if (isEnglishUi) "Talk" else "बात करें", if (isEnglishUi) "Talk to ${assistantName} by voice" else "${assistantName} से आवाज़ में बात करें", Icons.Default.Mic) {
                navController.navigate("voice")
            },
            ActionItem(if (isEnglishUi) "Type a message" else "संदेश लिखें", if (isEnglishUi) "Ask a question or give an instruction by text" else "टेक्स्ट में सवाल या निर्देश दें", Icons.AutoMirrored.Filled.Message) {
                navController.navigate("chat")
            },
            ActionItem(if (isEnglishUi) "Learn" else "सीखें", if (isEnglishUi) "Explore the 18 chapters of the Gita and your learning progress" else "गीता के 18 अध्याय और अपनी पढ़ाई की प्रगति देखें", Icons.Default.School) {
                context.startActivity(android.content.Intent(context, CurriculumLearningActivity::class.java))
            },
            ActionItem(if (isEnglishUi) "Ask with camera" else "कैमरे से पूछें", if (isEnglishUi) "Understand what is in front of you using the camera" else "सामने की चीज़ को कैमरे से समझें", Icons.Default.CameraAlt) {
                navController.navigate("visual_lens")
            },
            ActionItem(if (isEnglishUi) "Control PC from phone" else "फोन से PC चलाएँ", if (isEnglishUi) "Pair your PC, then give commands by voice or text" else "पहले PC जोड़ें, फिर बोलकर या लिखकर आदेश दें", Icons.Default.Devices) {
                navController.navigate("device_center")
            },
            ActionItem(if (isEnglishUi) "Control phone apps" else "फोन ऐप चलाएँ", if (isEnglishUi) "Grant permission to perform tasks in phone apps" else "अनुमति देकर फोन के ऐप्स पर काम करवाएँ", Icons.Default.AutoAwesome) {
                context.startActivity(android.content.Intent(context, OperatorActivity::class.java))
            }
        )
        val moreActions = listOf(
            ActionItem(if (isEnglishUi) "Expert Studio" else "विशेषज्ञ स्टूडियो", if (isEnglishUi) "For specialist questions and technical help" else "विशेष सवालों और तकनीकी मदद के लिए", Icons.Default.AutoAwesome) {
                navController.navigate("expert_studio")
            },
            ActionItem(if (isEnglishUi) "Project Lab" else "प्रोजेक्ट लैब", if (isEnglishUi) "Plan larger tasks and track progress" else "बड़े काम की योजना और प्रगति", Icons.Default.Web) {
                navController.navigate("project_lab")
            },
            ActionItem(if (isEnglishUi) "Memory and backup" else "यादें और बैकअप", if (isEnglishUi) "Saved memories and secure backups" else "सहेजी गई यादें और सुरक्षित कॉपी", Icons.Default.Security) {
                navController.navigate("data_vault")
            },
            ActionItem(if (isEnglishUi) "Build a website" else "वेबसाइट बनाना", if (isEnglishUi) "Start a website project" else "वेबसाइट का काम शुरू करें", Icons.Default.Web) {
                ForgeController.start(context, "Create a modern responsive website")
                navController.navigate("forge")
            },
            ActionItem(if (isEnglishUi) "Other AI tools" else "अन्य AI टूल", if (isEnglishUi) "Additional features" else "अतिरिक्त सुविधाएँ", Icons.Default.Security) {
                navController.navigate("agent_council")
            }
        )

        Column(
            modifier = modifier.fillMaxSize().nightSky().navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 72.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (isEnglishUi) "What would you like to do?" else "आप क्या करना चाहते हैं?",
                        color = colors.textPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    Text(
                        if (isEnglishUi) "Choose a task — speak or type your instructions to Shraddha." else "काम चुनें — निर्देश श्रद्धा को बोलें या लिखें।",
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
            }
            Text(if (isEnglishUi) "Libraries" else "लाइब्रेरी", color = colors.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            libraryActions.forEach { ActionCard(it) }
            Text(if (isEnglishUi) "Everyday tasks" else "रोज़ के काम", color = colors.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            ActionGrid(mainActions)
            Column(
                Modifier.fillMaxWidth().animateContentSize()
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.surfaceGlass)
                    .border(1.dp, colors.accent.copy(alpha = 0.34f), RoundedCornerShape(20.dp))
                    .clickable { showMore = !showMore }.padding(15.dp)
            ) {
                Text(if (showMore) { if (isEnglishUi) "Hide less-used tools  ▲" else "कम उपयोग होने वाले टूल छिपाएँ  ▲" } else { if (isEnglishUi) "More features  ▼" else "अन्य सुविधाएँ  ▼" },
                    color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(if (isEnglishUi) "These tools are not needed for everyday use." else "ये रोज़ इस्तेमाल के लिए ज़रूरी नहीं हैं।", color = colors.textSecondary, fontSize = 12.sp)
                AnimatedVisibility(showMore) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
                        ActionGrid(moreActions)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
}

@Composable
private fun ActionGrid(items: List<ActionItem>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                rowItems.forEach { item ->
                    ActionCard(item, Modifier.weight(1f))
                }
                if (rowItems.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ActionCard(item: ActionItem, modifier: Modifier = Modifier) {
    val colors = LocalNovaColors.current
    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceRaised)
            .border(1.dp, colors.surfaceBorder, RoundedCornerShape(18.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = item.action)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(item.icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(21.dp))
        }
        Text(
            item.title,
            color = colors.textPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
        Text(
            item.explanation,
            color = colors.textSecondary,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}
