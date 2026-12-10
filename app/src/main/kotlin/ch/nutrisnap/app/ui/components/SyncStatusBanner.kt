package ch.nutrisnap.app.ui.components

import ch.nutrisnap.app.ui.theme.NutriFont
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.nutrisnap.app.data.supabase.SyncState
import ch.nutrisnap.app.data.supabase.SyncStatusHolder
import ch.nutrisnap.app.service.SyncQueueWorker
import kotlinx.coroutines.delay
import ch.nutrisnap.app.ui.theme.NutriPillShape

/**
 * Overlay-Chip oben rechts – nimmt im Idle-Zustand **keinen Layout-Platz** ein
 * (kein Statusleisten-Gap mehr). Vorher hat ein immer präsenter Box-Container mit
 * windowInsetsPadding(statusBars) den gesamten Content dauerhaft nach unten geschoben.
 *
 * Nur bei laufender Voll-Sync oder Fehler sichtbar. Stuck-Guard nach 45s / ERROR nach 8s.
 */
@Composable
fun SyncStatusBanner() {
    val status by SyncStatusHolder.status.collectAsStateWithLifecycle()
    // Offene Outbox-Einträge sind kein kurzer Hinweis, sondern ein Zustand: solange
    // etwas aussteht, liegen Änderungen nur lokal vor. Der Chip bleibt dann sichtbar
    // und lässt sich antippen, um sofort erneut zu versuchen.
    val hasPending = status.pending > 0
    val visible = status.state == SyncState.SYNCING || status.state == SyncState.ERROR || hasPending

    LaunchedEffect(status.state, status.activeOps) {
        if (status.state == SyncState.SYNCING) {
            while (true) {
                delay(10_000)
                SyncStatusHolder.clearStaleSyncing(45)
            }
        }
    }

    LaunchedEffect(status.state, hasPending) {
        if (status.state == SyncState.ERROR && !hasPending) {
            // Kurzer Hinweis, dann weg – Postgres-Jargon soll nicht stören
            delay(5_000)
            SyncStatusHolder.clearStaleSyncing(0)
        }
    }

    // AnimatedVisibility aussen: Höhe 0 wenn unsichtbar → kein Leerraum unter der Statusleiste
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(initialScale = 0.85f),
        exit = fadeOut() + scaleOut(targetScale = 0.85f)
    ) {
        val isSyncing = status.state == SyncState.SYNCING
        val isError = status.state == SyncState.ERROR || (hasPending && !isSyncing)
        val scheme = MaterialTheme.colorScheme
        val bg = if (isError) scheme.errorContainer else scheme.secondaryContainer
        val fg = if (isError) scheme.onErrorContainer else scheme.onSecondaryContainer
        // Laufender Sync: nur kleiner Spinner (kein Text) – sonst überdeckt der Chip
        // den rechten Hub-Tab „KI-Koch“. Fehler: kurze, verständliche Meldung.
        val errorLabel = when {
            !isError -> null
            hasPending -> "${status.pending} warten auf Sync"
            else -> {
                val detail = status.lastError?.trim().orEmpty()
                when {
                    detail.isBlank() -> "Sync fehlgeschlagen"
                    detail.length <= 36 -> detail
                    else -> detail.take(34) + "…"
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 2.dp, end = 10.dp),
            contentAlignment = Alignment.TopEnd
        ) {
            Row(
                modifier = Modifier
                    .shadow(3.dp, NutriPillShape)
                    .clip(NutriPillShape)
                    .background(bg)
                    .then(
                        if (hasPending) {
                            Modifier.clickable { SyncQueueWorker.retryNow() }
                        } else Modifier
                    )
                    .padding(
                        horizontal = if (errorLabel != null) 8.dp else 6.dp,
                        vertical = if (errorLabel != null) 4.dp else 6.dp
                    ),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isError) {
                    Icon(Icons.Default.CloudOff, null, modifier = Modifier.size(12.dp), tint = fg)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = errorLabel!!,
                        color = fg,
                        fontSize = NutriFont.Caption,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.8.dp,
                        color = fg
                    )
                }
            }
        }
    }
}
