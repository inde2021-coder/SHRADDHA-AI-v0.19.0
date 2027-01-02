package com.Lia.assistant.ui.screens.about

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.fx.LiaOrb3D
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.SerifFontFamily
import com.Lia.assistant.ui.theme.nightSky
import com.Lia.assistant.voice.NovaOrbState
import `in`.shraddha.ai.R

private const val DEVELOPER_NAME = "Shrad Patel"
private const val DEVELOPER_EMAIL = "inde2021@gmail.com"

@Composable
fun AboutScreen(navController: NavController, modifier: Modifier = Modifier) {
    val colors = LocalNovaColors.current
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val assistantName = NovaPreferences.getString(
        context, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.FULL_NAME
    ).trim().ifBlank { AssistantBrand.FULL_NAME }
    val details = androidx.compose.runtime.remember(context) {
        runCatching {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val versionCode = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            Triple(info.versionName ?: "Unknown", versionCode, context.packageName)
        }.getOrElse { Triple("Unknown", 0L, context.packageName) }
    }

    Column(
        modifier = modifier.fillMaxSize().nightSky().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
            }
            Text(if (isEnglishUi) "About Shraddha AI" else "श्रद्धा AI के बारे में", color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        Spacer(Modifier.height(12.dp))
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.size(76.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                    LiaOrb3D(state = NovaOrbState.IDLE, size = 76.dp, amplitude = 0f, assistantName = assistantName)
                }
                Spacer(Modifier.height(8.dp))
                Text(assistantName, fontFamily = SerifFontFamily, fontSize = 27.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                Text(if (isEnglishUi) "YOUR PERSONAL AI ASSISTANT" else "आपकी निजी AI सहायक", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.7.sp)
                Spacer(Modifier.height(6.dp))
                Text(if (isEnglishUi) "Version ${details.first}  •  Build ${details.second}" else "संस्करण ${details.first}  •  बिल्ड ${details.second}", color = colors.textSecondary, fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(14.dp))
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(if (isEnglishUi) "CREATOR" else "निर्माता", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier.fillMaxWidth()
                        .height(320.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .shadow(8.dp, RoundedCornerShape(22.dp))
                        .padding(4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.shraddha_developer),
                        contentDescription = if (isEnglishUi) "Full portrait of the Shraddha AI developer" else "श्रद्धा AI डेवलपर का पूरा चित्र",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(DEVELOPER_NAME, color = colors.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center)
                Text(if (isEnglishUi) "Founder & Developer • Shraddha AI" else "संस्थापक और डेवलपर • श्रद्धा AI", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                Spacer(Modifier.height(10.dp))
                Text(
                    if (isEnglishUi) "Creator of Shraddha AI — bringing voice assistance, useful AI tools and connected-device features together in one app." else "श्रद्धा AI के निर्माता — आवाज़ आधारित सहायता, उपयोगी AI टूल और कनेक्टेड डिवाइस सुविधाएँ एक ही ऐप में उपलब्ध कराने का प्रयास।",
                    color = colors.textSecondary, fontSize = 13.sp, lineHeight = 20.sp
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .clickable { copyDeveloperEmail(context) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Email, contentDescription = null, tint = colors.accent)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(if (isEnglishUi) "Contact developer" else "डेवलपर से संपर्क", color = colors.textSecondary, fontSize = 12.sp)
                        Text(DEVELOPER_EMAIL, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Icon(Icons.Default.ContentCopy, contentDescription = if (isEnglishUi) "Copy email" else "ईमेल कॉपी करें", tint = colors.accent)
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        InfoCard(if (isEnglishUi) "About Shraddha AI" else "श्रद्धा AI के बारे में", Icons.Default.Info) {
            Text(
                if (isEnglishUi) "Shraddha AI is a personal assistant for Hindi and English. Voice conversations automatically detect supported Hindi or English speech. It includes AI chat, memory and optional phone and PC tools." else "श्रद्धा AI हिन्दी और English के लिए एक निजी सहायक है। आवाज़ से बातचीत में यह हिन्दी या English को अपने-आप पहचानती है। इसमें AI चैट, मेमोरी और वैकल्पिक फोन व PC टूल शामिल हैं।",
                color = colors.textPrimary, fontSize = 13.sp, lineHeight = 20.sp
            )
        }

        Spacer(Modifier.height(12.dp))
        InfoCard(if (isEnglishUi) "Shraddha AI features" else "श्रद्धा की सुविधाएँ", Icons.Default.Security) {
            AboutBullet(if (isEnglishUi) "Speak naturally and hear replies" else "आवाज़ से बोलें और जवाब सुनें")
            AboutBullet(if (isEnglishUi) "Chat with supported AI providers" else "उपलब्ध AI प्रदाताओं से चैट करें")
            AboutBullet(if (isEnglishUi) "Automatically detect Hindi or English during conversations" else "बातचीत में हिन्दी या English अपने-आप पहचानें")
            AboutBullet(if (isEnglishUi) "Keep conversation history and optional memory" else "बातचीत का इतिहास और वैकल्पिक मेमोरी सुरक्षित रखें")
            AboutBullet(if (isEnglishUi) "Get help with Visual Lens and the camera" else "Visual Lens और कैमरे से सहायता लें")
            AboutBullet(if (isEnglishUi) "Control phone features and apps with Accessibility permission" else "Accessibility अनुमति से फोन और ऐप नियंत्रित करें")
            AboutBullet(if (isEnglishUi) "Connect the Windows companion for supported PC features" else "सहायता प्राप्त PC सुविधाओं के लिए Windows companion जोड़ें")
            AboutBullet(if (isEnglishUi) "Customize the assistant name, avatar, voice and orb style" else "सहायक का नाम, अवतार, आवाज़ और orb शैली बदलें")
            Text(if (isEnglishUi) "Some features require permissions, setup, an internet connection or a compatible device." else "कुछ सुविधाओं के लिए अनुमति, सेटअप, इंटरनेट या अनुकूल डिवाइस आवश्यक है।", color = colors.textSecondary, fontSize = 12.sp, lineHeight = 15.sp)
        }

        Spacer(Modifier.height(12.dp))
        InfoCard(if (isEnglishUi) "Technology & app information" else "तकनीक और ऐप की जानकारी", Icons.Default.Code) {
            AboutDetail(if (isEnglishUi) "AI providers" else "AI प्रदाता", "Gemini • OpenAI • Groq • Claude • Perplexity")
            AboutDetail(if (isEnglishUi) "Conversation languages" else "भाषाएँ", "Hindi • English")
            AboutDetail(if (isEnglishUi) "App ID" else "ऐप ID", details.third)
            AboutDetail(if (isEnglishUi) "Android support" else "Android समर्थन", "Android 8.0 (API 26) and later")
        }

        Spacer(Modifier.height(14.dp))
        Text(if (isEnglishUi) "MADE WITH CARE IN INDIA" else "भारत में स्नेह से बनाया गया", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(5.dp))
        Text("© 2027 Shrad Patel • Shraddha AI", color = colors.textSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun InfoCard(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalNovaColors.current
    NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = colors.accent)
                Text(title, color = colors.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 9.dp))
            }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun AboutBullet(text: String) {
    val colors = LocalNovaColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text("✦", color = colors.accent, fontSize = 12.sp)
        Text(text, color = colors.textPrimary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun AboutDetail(label: String, value: String) {
    val colors = LocalNovaColors.current
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, color = colors.textSecondary, fontSize = 12.sp)
        Text(value, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

private fun copyDeveloperEmail(context: Context) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Shraddha AI developer email", DEVELOPER_EMAIL))
    Toast.makeText(context, if (context.resources.configuration.locales[0].language == "en") "Developer email copied" else "डेवलपर का ईमेल कॉपी हो गया", Toast.LENGTH_SHORT).show()
}
