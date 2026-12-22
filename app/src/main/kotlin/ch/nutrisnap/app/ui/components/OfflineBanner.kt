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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.nutrisnap.app.data.supabase.SyncStatusHolder

@Composable
fun OfflineBanner(isOnline: Boolean) {
    // Der Sync-Hinweis oben rechts läge genau auf diesem Balken, deshalb steht die Zahl hier.
    val pending = SyncStatusHolder.status.collectAsStateWithLifecycle().value.pending
    AnimatedVisibility(
        visible = !isOnline,
        enter = slideInVertically() + fadeIn(),
        exit  = slideOutVertically() + fadeOut()
    ) {
        Box(
            // Unter der Statusleiste statt darüber: Uhrzeit und Akku bleiben lesbar.
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .background(MaterialTheme.colorScheme.error)
                .padding(vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (pending > 0) "Kein Internet · $pending warten auf Sync"
                else "Kein Internet – Offline-Modus aktiv",
                color = MaterialTheme.colorScheme.onError, fontSize = NutriFont.Body, fontWeight = FontWeight.Medium
            )
        }
    }
}
