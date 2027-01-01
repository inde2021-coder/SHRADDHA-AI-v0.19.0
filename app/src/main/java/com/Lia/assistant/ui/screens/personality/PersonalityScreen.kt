package com.Lia.assistant.ui.screens.personality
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.NovaAppState
import com.Lia.assistant.data.Personality
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun PersonalityScreen(
    navController: NavController,
    appState: NovaAppState,
    modifier: Modifier = Modifier
) {
    val colors = LocalNovaColors.current
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"

    Column(
        modifier = modifier
            .fillMaxSize()
            .nightSky().navigationBarsPadding()
            .padding(16.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = if (isEnglishUi) "Back" else "वापस",
                    tint = colors.textPrimary
                )
            }
            Text(
                text = if (isEnglishUi) "Choose personality" else "व्यक्तित्व चुनें",
                style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = if (isEnglishUi) "Changes apply immediately to voice and chat." else "बदलाव वॉइस और चैट में तुरंत लागू होंगे।",
            fontSize = 13.sp,
            color = colors.accent,
            modifier = Modifier.padding(start = 12.dp)
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Grid of 10 personality glass cards
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            items(Personality.entries) { item ->
                val isSelected = item == appState.personality
                val cardShape = RoundedCornerShape(20.dp)

                val borderModifier = Modifier.border(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (isSelected) colors.accent else colors.surfaceBorder,
                    shape = cardShape
                )

                Box(
                    modifier = Modifier
                        .clip(cardShape)
                        .then(borderModifier)
                        .background(if (isSelected) colors.surfaceRaised else colors.surfaceGlass)
                        .clickable { appState.applyPersonality(context, item) }
                        .padding(16.dp)
                ) {
                    Column {
                        Text(
                            text = item.icon,
                            fontSize = 28.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = item.displayName,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelected) colors.accent else colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = item.description,
                            fontSize = 12.sp,
                            color = colors.textSecondary,
                            lineHeight = 16.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
