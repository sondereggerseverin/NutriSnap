package ch.nutrisnap.app.ui.screens.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.nutrisnap.app.BuildConfig
import ch.nutrisnap.app.ui.theme.NutriFont
import ch.nutrisnap.app.ui.theme.NutriRadius
import ch.nutrisnap.app.ui.theme.NutriSpacing
import ch.nutrisnap.app.utils.AppUpdate

/** Hinweis zuoberst unter «Mehr», nur wenn ein neuerer Build bereitliegt. */
@Composable
internal fun AppUpdateCard() {
    val context = LocalContext.current
    val installed = AppUpdate.installedBuild(context)
    val latest by AppUpdate.latestBuild.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (installed > 0) AppUpdate.check() }

    val newer = latest?.takeIf { installed in 1 until it } ?: return
    Card(
        onClick = {
            // Der Browser lädt die APK, installiert wird sie wie gewohnt von Hand.
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdate.DOWNLOAD_URL))) }
        },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(NutriRadius.lg),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
    ) {
        Row(
            Modifier.padding(NutriSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NutriSpacing.md)
        ) {
            Icon(Icons.Default.FileDownload, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Column(Modifier.weight(1f)) {
                Text(
                    "Neue Version laden",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = NutriFont.Title,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Text(
                    "Build $newer, installiert ist $installed",
                    fontSize = NutriFont.Small,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
        }
    }
}

/** Fusszeile unter «Mehr»: welcher Stand installiert ist. */
@Composable
internal fun AppVersionLine() {
    val installed = AppUpdate.installedBuild(LocalContext.current)
    Text(
        "NutriSnap ${BuildConfig.VERSION_NAME} · " + if (installed > 0) "Build $installed" else "lokaler Build",
        fontSize = NutriFont.Caption,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = NutriSpacing.sm)
    )
}
