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
import androidx.compose.ui.graphics.FilterQuality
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
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "वापस", tint = colors.textPrimary)
            }
            Text("श्रद्धा AI के बारे में", color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        Spacer(Modifier.height(12.dp))
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.size(76.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                    LiaOrb3D(state = NovaOrbState.IDLE, size = 76.dp, amplitude = 0f, assistantName = assistantName)
                }
                Spacer(Modifier.height(8.dp))
                Text(assistantName, fontFamily = SerifFontFamily, fontSize = 27.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                Text("आपकी निजी AI सहायक", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.7.sp)
                Spacer(Modifier.height(6.dp))
                Text("संस्करण ${details.first}  •  बिल्ड ${details.second}", color = colors.textSecondary, fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(14.dp))
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text("निर्माता", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Spacer(Modifier.height(12.dp))
                val developerPainter = painterResource(R.drawable.shraddha_developer)
                val sourceSize = developerPainter.intrinsicSize
                val sourceAspectRatio = if (
                    sourceSize.width.isFinite() && sourceSize.height.isFinite() &&
                    sourceSize.width > 0f && sourceSize.height > 0f
                ) {
                    sourceSize.width / sourceSize.height
                } else {
                    0.75f
                }
                Image(
                    painter = developerPainter,
                    contentDescription = "श्रद्धा AI डेवलपर का पूरा चित्र",
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.Center,
                    filterQuality = FilterQuality.High,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .aspectRatio(sourceAspectRatio)
                        .clip(RoundedCornerShape(22.dp))
                        .shadow(8.dp, RoundedCornerShape(22.dp))
                )
                Spacer(Modifier.height(14.dp))
                Text(DEVELOPER_NAME, color = colors.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center)
                Text("संस्थापक और डेवलपर • श्रद्धा AI", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                Spacer(Modifier.height(10.dp))
                Text(
                    "श्रद्धा AI के निर्माता — आवाज़ आधारित सहायता, उपयोगी AI टूल और कनेक्टेड डिवाइस सुविधाएँ एक ही ऐप में उपलब्ध कराने का प्रयास।",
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
                        Text("डेवलपर से संपर्क", color = colors.textSecondary, fontSize = 12.sp)
                        Text(DEVELOPER_EMAIL, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, softWrap = true)
                    }
                    Icon(Icons.Default.ContentCopy, contentDescription = "ईमेल कॉपी करें", tint = colors.accent)
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        InfoCard("श्रद्धा AI के बारे में", Icons.Default.Info) {
            Text(
                "श्रद्धा AI हिंदी, Hinglish और English के लिए एक निजी सहायक के रूप में बनाई गई है। इसमें आवाज़ से बातचीत, AI चैट, मेमोरी और वैकल्पिक फोन व PC टूल शामिल हैं।",
                color = colors.textPrimary, fontSize = 13.sp, lineHeight = 20.sp
            )
        }

        Spacer(Modifier.height(12.dp))
        InfoCard("श्रद्धा की सुविधाएँ", Icons.Default.Security) {
            AboutBullet("आवाज़ से बोलें और जवाब सुनें")
            AboutBullet("उपलब्ध AI प्रदाताओं से चैट करें")
            AboutBullet("हिंदी, Hinglish और English में उपयोग करें")
            AboutBullet("बातचीत का इतिहास और वैकल्पिक मेमोरी सुरक्षित रखें")
            AboutBullet("Visual Lens और कैमरे से सहायता लें")
            AboutBullet("Accessibility अनुमति से फोन और ऐप नियंत्रित करें")
            AboutBullet("सहायता प्राप्त PC सुविधाओं के लिए Windows companion जोड़ें")
            AboutBullet("सहायक का नाम, अवतार, आवाज़ और orb शैली बदलें")
            Text("कुछ सुविधाओं के लिए अनुमति, सेटअप, इंटरनेट या अनुकूल डिवाइस आवश्यक है।", color = colors.textSecondary, fontSize = 13.sp, lineHeight = 19.sp)
        }

        Spacer(Modifier.height(12.dp))
        InfoCard("तकनीक और ऐप की जानकारी", Icons.Default.Code) {
            AboutDetail("AI प्रदाता", "Gemini • OpenAI • Groq • Claude • Perplexity")
            AboutDetail("भाषाएँ", "Hindi • Hinglish • English")
            AboutDetail("ऐप ID", details.third)
            AboutDetail("Android समर्थन", "Android 8.0 (API 26) और उससे नए संस्करण")
        }

        Spacer(Modifier.height(14.dp))
        Text("भारत में स्नेह से बनाया गया", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(5.dp))
        Text("© 2026 Shrad Patel • Shraddha AI", color = colors.textSecondary, fontSize = 12.sp)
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
        Text(text, color = colors.textPrimary, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(start = 8.dp))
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
    Toast.makeText(context, "डेवलपर का ईमेल कॉपी हो गया", Toast.LENGTH_SHORT).show()
}
