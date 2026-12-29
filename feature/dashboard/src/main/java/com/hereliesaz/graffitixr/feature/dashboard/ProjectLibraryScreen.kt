// FILE: feature/dashboard/src/main/java/com/hereliesaz/graffitixr/feature/dashboard/ProjectLibraryScreen.kt
package com.hereliesaz.graffitixr.feature.dashboard

import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
import com.hereliesaz.graffitixr.design.convey.gxrOutline
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.hereliesaz.graffitixr.design.components.GxrButton
import com.hereliesaz.graffitixr.design.components.GxrChip
import compose.conveyance.foundation.ConveyHold
import compose.conveyance.foundation.ConveyLabels
import com.hereliesaz.graffitixr.design.components.GxrButtonKind
import com.hereliesaz.graffitixr.design.theme.BrandColors
import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.design.theme.AppStrings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.runtime.saveable.rememberSaveable

@Composable
fun ProjectLibraryScreen(
    projects: List<GraffitiProject>,
    onLoadProject: (GraffitiProject) -> Unit,
    onDeleteProject: (String) -> Unit,
    onNewProject: () -> Unit,
    onImportProject: (Uri) -> Unit,
    strings: AppStrings,
    isLoading: Boolean = false,
    // The Library is the app's start destination and has no rail (ConfigureRailItems is gated on
    // !showLibrary, so the Settings entry is unreachable from here) — a new user needing a different
    // language or handedness before creating a project had no way to change either. Defaults to a
    // no-op so existing previews/tests that don't care about Settings don't need to supply it.
    onOpenSettings: () -> Unit = {},
    // Set when a just-attempted import failed (corrupt file, wrong type, etc). Surfaced once as an
    // error HUD message, then cleared via onDismissImportError so it doesn't re-fire on the next
    // recomposition.
    importErrorMessage: String? = null,
    onDismissImportError: () -> Unit = {},
    // Offered only on a damaged project's card: the one way left to get its images out.
    onExportDamaged: (String, Uri) -> Unit = { _, _ -> },
) {
    var exportingId by rememberSaveable { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        val id = exportingId
        exportingId = null
        if (uri != null && id != null) onExportDamaged(id, uri)
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { onImportProject(it) }
    }

    val context = LocalContext.current
    LaunchedEffect(importErrorMessage) {
        if (importErrorMessage != null) {
            com.hereliesaz.graffitixr.design.feedback.HudMessages.show(importErrorMessage, long = true, error = true)
            onDismissImportError()
        }
    }

    // Hoisted once per composition instead of allocated per-item-per-recomposition inside the
    // LazyColumn below. NOTE: this uses the system locale (Locale.getDefault()), not the app's own
    // in-app language setting (AppLanguage isn't plumbed into this composable's scope) — a future
    // pass should thread the current AppLanguage's Locale through here instead.
    val lastModifiedFormat = remember { SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault()) }
    val holdHint = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.delete_hold_hint)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BrandColors.Ink)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // App intro header — always visible above the action buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = strings.lib.title,
                        style = MaterialTheme.typography.headlineLarge,
                        color = BrandColors.Bone,
                        textAlign = TextAlign.Start
                    )
                }
            }

            // New, Import and Settings, between the intro and the project list
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GxrButton(
                    help = HelpTopic.PROJECT_NEW,
                    text = strings.lib.newProject,
                    onClick = onNewProject,
                    kind = GxrButtonKind.Primary,
                )
                Spacer(modifier = Modifier.width(16.dp))
                GxrButton(
                    help = HelpTopic.IMPORT,
                    text = strings.lib.importProject,
                    onClick = { importLauncher.launch("*/*") },
                )
                Spacer(modifier = Modifier.width(16.dp))
                // The only route to Settings before a project exists — see onOpenSettings' doc.
                com.hereliesaz.graffitixr.design.components.GxrIconButton(
                    help = HelpTopic.SETTINGS,
                    onClick = onOpenSettings,
                    icon = Icons.Filled.Settings,
                    contentDescription = "Settings",
                )
            }

            // No projects: nothing but the New and Import buttons above.
            if (projects.isNotEmpty()) {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(projects) { project ->
                        compose.conveyance.foundation.ConveyCard(
                            // An explicit fill, because convey fills a card in the accent whenever the style's tone is one.
                            color = com.hereliesaz.graffitixr.design.theme.BrandColors.Raised,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .gxrOutline()
                                .helped(HelpTopic.PROJECT_OPEN)
                                .clickable { onLoadProject(project) },
                        ) {
                            // The project's design imagery fills the whole box (full-bleed); the
                            // name, date and delete control are overlaid over a bottom scrim so they
                            // stay legible over any artwork.
                            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                                if (project.thumbnailUri != null) {
                                    // Thumbnails are rewritten to a fixed filename, so Coil's default
                                    // cache key (the unchanging URI) serves a stale image after an edit.
                                    // Fold the file's last-modified time into the cache keys so a
                                    // regenerated thumbnail invalidates the cached one.
                                    val thumbUri = project.thumbnailUri!!
                                    val thumbCtx = androidx.compose.ui.platform.LocalContext.current
                                    val thumbStamp = thumbUri.path
                                        ?.let { java.io.File(it).lastModified() } ?: 0L
                                    val thumbKey = "$thumbUri:$thumbStamp"
                                    coil.compose.AsyncImage(
                                        model = coil.request.ImageRequest.Builder(thumbCtx)
                                            .data(thumbUri)
                                            .memoryCacheKey(thumbKey)
                                            .diskCacheKey(thumbKey)
                                            .build(),
                                        contentDescription = strings.lib.projectThumbnail,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = androidx.compose.ui.layout.ContentScale.Crop
                                    )
                                } else {
                                    Icon(
                                        Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.35f),
                                        modifier = Modifier.size(72.dp).align(Alignment.Center)
                                    )
                                }

                                // Bottom-up gradient scrim for text contrast.
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .height(110.dp)
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(
                                                    Color.Transparent,
                                                    Color.Black.copy(alpha = 0.8f)
                                                )
                                            )
                                        )
                                )

                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = project.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = BrandColors.Bone,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        val date = lastModifiedFormat.format(Date(project.lastModified))
                                        val note = when {
                                            project.isDamaged ->
                                                com.hereliesaz.graffitixr.design.R.string.lib_project_damaged
                                            // Said here because joining that mural again replaces this copy.
                                            project.id.startsWith("coop_") ->
                                                com.hereliesaz.graffitixr.design.R.string.lib_project_shared
                                            project.keptSharedCopy ->
                                                com.hereliesaz.graffitixr.design.R.string.lib_project_kept
                                            else -> null
                                        }?.let { androidx.compose.ui.res.stringResource(it) }
                                        Text(
                                            text = when {
                                                note == null -> date
                                                project.isDamaged -> note
                                                else -> "$note · $date"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = BrandColors.Mute
                                        )
                                        if (project.isDamaged) {
                                            Spacer(Modifier.height(8.dp))
                                            GxrButton(
                                                help = HelpTopic.PROJECT_SAVE_DAMAGED,
                                                text = androidx.compose.ui.res.stringResource(
                                                    com.hereliesaz.graffitixr.design.R.string.lib_save_damaged_files
                                                ),
                                                onClick = {
                                                    exportingId = project.id
                                                    exportLauncher.launch("${project.name}.zip")
                                                },
                                            )
                                        }
                                    }

                                    // Delete is a hold on the control itself: no confirmation popup.
                                    // ConveyHold takes text labels only, so its glyph is the X character.
                                    ConveyHold(
                                        onConfirm = { onDeleteProject(project.id) },
                                        labels = ConveyLabels(rest = "\u2715"),
                                        width = 56.dp,
                                        modifier = Modifier.helped(HelpTopic.PROJECT_DELETE),
                                        confirmActionLabel = strings.lib.deleteProjectDesc(project.name),
                                        // A tap or an early release says how it works, once per press.
                                        onCancel = {
                                            com.hereliesaz.graffitixr.design.feedback.HudMessages.show(holdHint)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Surfaces isLoading (set while loading the library or importing a project) so a large
        // .gxr import doesn't leave the user staring at an unresponsive screen with no feedback.
        if (isLoading) {
            com.hereliesaz.graffitixr.design.components.GxrYieldBar(
                progress = null,
                modifier = Modifier.align(Alignment.Center),
                width = 160.dp,
            )
        }
    }
}
