package com.Lia.assistant.ui.navigation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import com.Lia.assistant.ui.fx.LiaOrb3D
import com.Lia.assistant.ui.fx.NovaOrbStyle
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.depthSurface
import com.Lia.assistant.voice.NovaOrbState
import `in`.shraddha.ai.R

@Composable
fun ShraddhaBottomNavigation(
    navController: NavController,
    currentRoute: String?,
    modifier: Modifier = Modifier
) {
    val colors = LocalNovaColors.current
    val isEnglish = LocalContext.current.resources.configuration.locales[0].language == "en"
    val navShape = RoundedCornerShape(28.dp)

    Box(
        modifier = modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(66.dp)
                 .depthSurface(shape = navShape, elevation = 10.dp)
                .clip(navShape)
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(colors.surfaceRaised.copy(alpha = 0.98f), colors.surface.copy(alpha = 0.98f))
                    )
                )
                .border(1.dp, colors.accent.copy(alpha = 0.38f), navShape)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            NavItem(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Home,
                label = if (isEnglish) "Home" else "होम",
                accessibilityLabel = if (isEnglish) "Home" else "होम",
                isSelected = currentRoute == "home",
                onClick = { navigateTopLevel(navController, "home") }
            )
            NavItem(
                modifier = Modifier.weight(1f),
                icon = Icons.AutoMirrored.Filled.Chat,
                label = if (isEnglish) "Chat" else "सहायक",
                accessibilityLabel = if (isEnglish) "Assistant" else "सहायक",
                isSelected = currentRoute == "chat",
                onClick = { navigateTopLevel(navController, "chat") }
            )
            Box(modifier = Modifier.size(48.dp))
            NavItem(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Psychology,
                label = if (isEnglish) "Experts" else "विशेषज्ञ",
                accessibilityLabel = if (isEnglish) "Experts" else "विशेषज्ञ",
                isSelected = currentRoute == "expert_studio",
                onClick = { navigateTopLevel(navController, "expert_studio") }
            )
            NavItem(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Apps,
                label = if (isEnglish) "More" else "और",
                accessibilityLabel = if (isEnglish) "More" else "और",
                isSelected = currentRoute == "quick_actions",
                onClick = { navigateTopLevel(navController, "quick_actions") }
            )
        }

        Box(
            modifier = Modifier.offset(y = (-17).dp).size(64.dp)
                .clip(CircleShape)
                .clickable { navController.navigate("voice") },
            contentAlignment = Alignment.Center
        ) {
            LiaOrb3D(
                state = NovaOrbState.IDLE,
                size = 62.dp,
                amplitude = 0f,
                style = NovaOrbStyle.SATURN,
                assistantName = "Shraddha AI"
            )
            Image(
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = if (isEnglish) "Shraddha AI voice" else "श्रद्धा AI की आवाज़",
                modifier = Modifier.size(26.dp),
                contentScale = ContentScale.Fit
            )
        }
    }
}

@Composable
private fun NavItem(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    accessibilityLabel: String = label,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalNovaColors.current
    Column(
        modifier = modifier.clip(RoundedCornerShape(16.dp))
            .background(if (isSelected) colors.accent.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
            .border(if (isSelected) 1.dp else 0.dp, if (isSelected) colors.accent.copy(alpha = 0.55f) else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = accessibilityLabel,
            tint = if (isSelected) colors.accent else colors.textSecondary,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            fontSize = 10.sp,
            color = if (isSelected) colors.accent else colors.textSecondary
        )
    }
}


/** Keep one top-level destination stack and restore each tab instead of piling duplicate routes. */
private fun navigateTopLevel(navController: NavController, route: String) {
    navController.navigate(route) {
        popUpTo(navController.graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}
