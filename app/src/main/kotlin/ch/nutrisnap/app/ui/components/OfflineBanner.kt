package ch.nutrisnap.app.ui.components

import ch.nutrisnap.app.ui.theme.NutriFont
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun OfflineBanner(isOnline: Boolean) {
    AnimatedVisibility(
        visible = !isOnline,
        enter = slideInVertically() + fadeIn(),
        exit  = slideOutVertically() + fadeOut()
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.error).padding(vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Kein Internet - Offline-Modus aktiv",
                color = Color.White, fontSize = NutriFont.Body, fontWeight = FontWeight.Medium
            )
        }
    }
}
