package com.Lia.assistant.ui.navigation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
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
    val navShape = RoundedCornerShape(28.dp)

    Box(
        modifier = modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(66.dp)
                .depthSurface(shape = navShape, elevation = 6.dp)
                .clip(navShape)
                .background(colors.surfaceGlass)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            NavItem(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Home,
                label = "Home",
                isSelected = currentRoute == "home",
                onClick = { navController.navigate("home") { launchSingleTop = true } }
            )
            NavItem(
                modifier = Modifier.weight(1f),
                icon = Icons.AutoMirrored.Filled.Chat,
                label = "Assistant",
                isSelected = currentRoute == "chat",
                onClick = { navController.navigate("chat") { launchSingleTop = true } }
            )
            Box(modifier = Modifier.size(48.dp))
            NavItem(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Psychology,
                label = "Experts",
                isSelected = currentRoute == "expert_studio",
                onClick = { navController.navigate("expert_studio") { launchSingleTop = true } }
            )
            NavItem(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Apps,
                label = "More",
                isSelected = currentRoute == "quick_actions",
                onClick = { navController.navigate("quick_actions") { launchSingleTop = true } }
            )
        }

        Box(
            modifier = Modifier.offset(y = (-16).dp).size(62.dp)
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
                contentDescription = "Shraddha AI voice",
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
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalNovaColors.current
    Column(
        modifier = modifier.clip(RoundedCornerShape(16.dp))
            .background(if (isSelected) colors.surfaceRaised else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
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
