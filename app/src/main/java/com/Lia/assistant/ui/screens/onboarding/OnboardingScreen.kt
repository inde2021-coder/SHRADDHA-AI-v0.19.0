package com.Lia.assistant.ui.screens.onboarding
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.fx.LiaOrb3D
import com.Lia.assistant.ui.fx.NovaOrbStyle
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.SerifFontFamily
import com.Lia.assistant.ui.theme.nightSky
import com.Lia.assistant.voice.NovaOrbState
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.navigationBarsPadding

data class OnboardingPageData(
    val title: String,
    val description: String,
    val orbStyle: NovaOrbStyle,
    val orbState: NovaOrbState
)

@Composable
fun OnboardingScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val colors = LocalNovaColors.current
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val scope = rememberCoroutineScope()
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val compactLayout = screenHeightDp < 700
    val orbSize = (screenHeightDp.dp * 0.18f).coerceIn(112.dp, 176.dp)
    val assistantName = NovaPreferences.getString(
        context,
        NovaPreferences.Keys.ASSISTANT_NAME,
        AssistantBrand.NAME
    ).trim().ifBlank { AssistantBrand.NAME }

    val pages = listOf(
        OnboardingPageData(
            title = if (isEnglishUi) "A spark of light in the darkest night" else "अँधेरी रात में रोशनी का मोती",
            description = if (isEnglishUi) "Welcome to $assistantName. Hindi, Hinglish and English conversations, personal memory, and phone assistance—all in one place." else "$assistantName में आपका स्वागत है। हिंदी, Hinglish और English में बातचीत, personal memory और फोन की मदद—सब एक ही जगह।",
            orbStyle = NovaOrbStyle.NOVA,
            orbState = NovaOrbState.IDLE
        ),
        OnboardingPageData(
            title = if (isEnglishUi) "Speak in Hindi, Hinglish or English" else "हिंदी, Hinglish या English में बात करें",
            description = if (isEnglishUi) "$assistantName tries to reply in the same language and style that you use." else "आप जिस भाषा में बात करेंगे, $assistantName उसी भाषा और अंदाज़ में जवाब देने की कोशिश करेगा।",
            orbStyle = NovaOrbStyle.AURORA,
            orbState = NovaOrbState.LISTENING
        ),
        OnboardingPageData(
            title = if (isEnglishUi) "Control your phone hands-free" else "बिना हाथ लगाए फोन चलाएँ",
            description = if (isEnglishUi) "Open apps, place calls, and prepare WhatsApp messages by voice—with on-device assistance when permissions allow." else "आवाज़ से ऐप खोलें, कॉल करें और WhatsApp संदेश भेजें—अनुमति मिलने पर फोन पर ही voice assistance के साथ।",
            orbStyle = NovaOrbStyle.ENERGY,
            orbState = NovaOrbState.SPEAKING
        ),
        OnboardingPageData(
            title = "3D Website Forge",
            description = if (isEnglishUi) "Say, '$assistantName, build a cafe website' and watch your 3D animated website take shape in Forge Reactor." else "कहें, '$assistantName, ek cafe ki website banao' और Forge Reactor में अपनी 3D animated website बनते देखें।",
            orbStyle = NovaOrbStyle.ARCHER,
            orbState = NovaOrbState.CONNECTING
        )
    )

    val pagerState = rememberPagerState(pageCount = { pages.size })

    fun completeOnboarding() {
        NovaPreferences.putBoolean(context, NovaPreferences.Keys.HAS_ONBOARDED, true)
        navController.navigate("home") {
            popUpTo("onboarding") { inclusive = true }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .nightSky().navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Skip Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            NovaButton(
                text = if (isEnglishUi) "Skip" else "छोड़ें",
                onClick = { completeOnboarding() },
                type = NovaButtonType.TEXT
            )
        }

        // Pager
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { pageIndex ->
            val page = pages[pageIndex]
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier.size(orbSize),
                    contentAlignment = Alignment.Center
                ) {
                    LiaOrb3D(
                        state = page.orbState,
                        size = orbSize,
                        amplitude = if (page.orbState == NovaOrbState.SPEAKING) 0.5f else 0.1f,
                        style = page.orbStyle
                    )
                }

                Spacer(modifier = Modifier.height((orbSize * 0.12f).coerceIn(12.dp, 22.dp)))

                Text(
                    text = page.title,
                    fontFamily = SerifFontFamily,
                    fontSize = if (compactLayout) 22.sp else 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    lineHeight = if (compactLayout) 28.sp else 32.sp,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = page.description,
                    fontSize = 14.sp,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                    lineHeight = 22.sp,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Bottom Navigation: Indicator Dots + Next / Get Started
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (i in pages.indices) {
                    val isSelected = i == pagerState.currentPage
                    Box(
                        modifier = Modifier
                            .size(if (isSelected) 10.dp else 6.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) colors.accent else colors.surfaceBorder)
                    )
                }
            }

            Spacer(modifier = Modifier.height(if (compactLayout) 12.dp else 20.dp))

            val isLastPage = pagerState.currentPage == pages.size - 1
            NovaButton(
                text = if (isLastPage) { if (isEnglishUi) "Get started" else "शुरू करें" } else if (isEnglishUi) "Next" else "आगे बढ़ें",
                onClick = {
                    if (isLastPage) {
                        completeOnboarding()
                    } else {
                        scope.launch {
                            pagerState.animateScrollToPage(pagerState.currentPage + 1)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
