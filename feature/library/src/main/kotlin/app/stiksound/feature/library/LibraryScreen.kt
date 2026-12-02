package app.stiksound.feature.library

import android.media.MediaPlayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.stiksound.core.data.LibraryEntryUi
import app.stiksound.core.data.LibraryRepository
import app.stiksound.core.data.db.CollectionEntity
import app.stiksound.core.domain.LibraryConsent
import app.stiksound.core.domain.LibraryKind
import app.stiksound.core.ui.R
import app.stiksound.core.ui.theme.StikColors
import coil3.compose.rememberAsyncImagePainter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LibraryViewModel @Inject constructor(
    val repo: LibraryRepository,
) : ViewModel() {
    val consent: StateFlow<LibraryConsent> = repo.consentFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryConsent.UNSET)
    val autoSave: StateFlow<Boolean> = repo.autoSaveFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val entries: StateFlow<List<LibraryEntryUi>> = repo.entriesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val collections: StateFlow<List<CollectionEntity>> = repo.collectionsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun acceptConsent() = viewModelScope.launch { repo.acceptConsent() }
    fun declineConsent() = viewModelScope.launch { repo.declineConsent() }
    fun setAutoSave(enabled: Boolean) = viewModelScope.launch { repo.setAutoSave(enabled) }
    fun toggleFavorite(entry: LibraryEntryUi) = viewModelScope.launch { repo.toggleFavorite(entry.id, !entry.favorite) }
    fun renameEntry(id: String, name: String) = viewModelScope.launch { repo.renameEntry(id, name) }
    fun deleteEntry(id: String) = viewModelScope.launch { repo.deleteEntry(id) }
    fun createCollection(name: String) = viewModelScope.launch { runCatching { repo.createCollection(name) } }
    fun deleteCollection(id: String) = viewModelScope.launch { repo.deleteCollection(id) }
    fun setEntryCollections(entryId: String, colIds: List<String>) =
        viewModelScope.launch { repo.setEntryCollections(entryId, colIds) }
}

@Composable
fun LibraryConsentDialog(
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDecline,
        containerColor = StikColors.Surface,
        titleContentColor = StikColors.Text,
        textContentColor = StikColors.Muted,
        title = { Text(stringResource(R.string.library_consent_title)) },
        text = { Text(stringResource(R.string.library_consent_body_desktop)) },
        confirmButton = {
            TextButton(onClick = onAccept) {
                Text(stringResource(R.string.library_consent_accept), color = StikColors.Accent, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDecline) {
                Text(stringResource(R.string.library_consent_decline), color = StikColors.Muted)
            }
        },
    )
}

@Composable
fun LibraryScreen(
    onBack: () -> Unit,
    onPickEntry: (LibraryEntryUi) -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val autoSave by viewModel.autoSave.collectAsStateWithLifecycle()
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val collections by viewModel.collections.collectAsStateWithLifecycle()

    var tabAudio by remember { mutableStateOf(false) }
    var mediaFilter by remember { mutableStateOf<LibraryKind?>(null) }
    var favoritesOnly by remember { mutableStateOf(false) }
    var activeCollectionId by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }

    var newCollectionDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<LibraryEntryUi?>(null) }
    var deleteTarget by remember { mutableStateOf<LibraryEntryUi?>(null) }
    var collectionAssignTarget by remember { mutableStateOf<LibraryEntryUi?>(null) }

    var playingAudioId by remember { mutableStateOf<String?>(null) }
    val player = remember { MediaPlayer() }
    DisposableEffect(Unit) {
        onDispose { runCatching { player.release() } }
    }

    val filtered = remember(entries, tabAudio, mediaFilter, favoritesOnly, activeCollectionId, query) {
        val q = query.trim().lowercase()
        entries.filter { e ->
            val kindOk = if (tabAudio) {
                e.kind == LibraryKind.AUDIO
            } else {
                e.kind != LibraryKind.AUDIO && (mediaFilter == null || e.kind == mediaFilter)
            }
            val favOk = !favoritesOnly || e.favorite
            val colOk = activeCollectionId == null || activeCollectionId in e.collectionIds
            val qOk = q.isEmpty() || e.sourceName.lowercase().contains(q)
            kindOk && favOk && colOk && qOk
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StikColors.Bg)
            .safeDrawingPadding()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(StikColors.Surface),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.library_back), tint = StikColors.Text)
                }
                Text(stringResource(R.string.library_btn), color = StikColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.library_auto_save), color = StikColors.Muted, fontSize = 12.sp)
                Switch(
                    checked = autoSave,
                    onCheckedChange = viewModel::setAutoSave,
                    colors = SwitchDefaults.colors(checkedThumbColor = StikColors.OnAccent, checkedTrackColor = StikColors.Accent),
                )
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = StikColors.Muted) },
            placeholder = { Text(stringResource(R.string.library_search_placeholder), fontSize = 13.sp) },
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(false to R.string.library_tab_media, true to R.string.library_tab_audio).forEach { (isAudio, labelRes) ->
                val selected = tabAudio == isAudio
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) StikColors.Accent else StikColors.Surface)
                        .clickable { tabAudio = isAudio },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(labelRes),
                        color = if (selected) StikColors.OnAccent else StikColors.Text,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!tabAudio) {
                FilterChip(stringResource(R.string.library_collections_all), mediaFilter == null) { mediaFilter = null }
                FilterChip(stringResource(R.string.library_filter_image), mediaFilter == LibraryKind.IMAGE) { mediaFilter = LibraryKind.IMAGE }
                FilterChip(stringResource(R.string.library_filter_gif), mediaFilter == LibraryKind.GIF) { mediaFilter = LibraryKind.GIF }
                FilterChip(stringResource(R.string.library_filter_video), mediaFilter == LibraryKind.VIDEO) { mediaFilter = LibraryKind.VIDEO }
            }
            FilterChip("★ ${stringResource(R.string.library_favorites)}", favoritesOnly) { favoritesOnly = !favoritesOnly }
            collections.forEach { col ->
                FilterChip(col.name, activeCollectionId == col.id) {
                    activeCollectionId = if (activeCollectionId == col.id) null else col.id
                }
            }
            IconButton(onClick = { newCollectionDialog = true }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.library_collection_new), tint = StikColors.Accent)
            }
        }

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.library_empty), color = StikColors.Muted, fontSize = 14.sp)
            }
        } else if (tabAudio) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.id }) { entry ->
                    val playing = playingAudioId == entry.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(StikColors.Surface)
                            .border(1.dp, StikColors.Border, RoundedCornerShape(12.dp))
                            .clickable(enabled = !entry.missing) { onPickEntry(entry) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(
                            enabled = !entry.missing,
                            onClick = {
                                if (playing) {
                                    runCatching { player.stop() }
                                    playingAudioId = null
                                } else {
                                    runCatching {
                                        player.reset()
                                        player.setDataSource(entry.assetFile.absolutePath)
                                        player.setOnCompletionListener { playingAudioId = null }
                                        player.prepare()
                                        player.start()
                                        playingAudioId = entry.id
                                    }
                                }
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(StikColors.Accent),
                        ) {
                            Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, contentDescription = null, tint = StikColors.OnAccent)
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.sourceName, color = StikColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (entry.missing) stringResource(R.string.library_missing_file) else "${entry.format.uppercase()} · ${(entry.durationMs ?: 0) / 1000.0}s",
                                color = if (entry.missing) StikColors.Danger else StikColors.Muted,
                                fontSize = 11.sp,
                            )
                        }

                        IconButton(onClick = { viewModel.toggleFavorite(entry) }) {
                            Icon(
                                if (entry.favorite) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = null,
                                tint = if (entry.favorite) StikColors.Accent else StikColors.Muted,
                            )
                        }
                        IconButton(onClick = { renameTarget = entry }) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.library_rename), tint = StikColors.Muted)
                        }
                        IconButton(onClick = { deleteTarget = entry }) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.library_delete), tint = StikColors.Muted)
                        }
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.id }) { entry ->
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(StikColors.Surface)
                            .border(1.dp, if (entry.missing) StikColors.Danger else StikColors.Border, RoundedCornerShape(12.dp))
                            .clickable(enabled = !entry.missing) { onPickEntry(entry) },
                    ) {
                        val previewTarget = entry.thumbFile ?: entry.assetFile.takeIf { !entry.missing }
                        if (previewTarget != null) {
                            Image(
                                painter = rememberAsyncImagePainter(previewTarget),
                                contentDescription = entry.sourceName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        if (entry.animated || entry.kind == LibraryKind.VIDEO) {
                            Text(
                                text = if (entry.kind == LibraryKind.VIDEO) "VIDEO" else stringResource(R.string.library_animated_badge),
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(4.dp)
                                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }

                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(Color.Black.copy(alpha = 0.68f))
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (entry.favorite) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = null,
                                tint = if (entry.favorite) StikColors.Accent else Color.White,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clickable { viewModel.toggleFavorite(entry) },
                            )
                            Icon(
                                Icons.Default.Add,
                                contentDescription = stringResource(R.string.library_collections_btn),
                                tint = Color.White,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clickable { collectionAssignTarget = entry },
                            )
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = stringResource(R.string.library_delete),
                                tint = StikColors.Danger,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clickable { deleteTarget = entry },
                            )
                        }
                    }
                }
            }
        }
    }

    if (newCollectionDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newCollectionDialog = false },
            containerColor = StikColors.Surface,
            title = { Text(stringResource(R.string.library_collection_new), color = StikColors.Text) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.library_collection_name_placeholder)) },
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.createCollection(name); newCollectionDialog = false }) {
                    Text(stringResource(R.string.library_save), color = StikColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { newCollectionDialog = false }) {
                    Text(stringResource(R.string.library_delete_cancel), color = StikColors.Muted)
                }
            },
        )
    }

    renameTarget?.let { target ->
        var name by remember { mutableStateOf(target.sourceName) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = StikColors.Surface,
            title = { Text(stringResource(R.string.library_rename), color = StikColors.Text) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { viewModel.renameEntry(target.id, name); renameTarget = null }) {
                    Text(stringResource(R.string.library_save), color = StikColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(R.string.library_delete_cancel), color = StikColors.Muted)
                }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = StikColors.Surface,
            title = { Text(stringResource(R.string.library_delete), color = StikColors.Text) },
            text = { Text(stringResource(R.string.library_delete_confirm), color = StikColors.Muted) },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteEntry(target.id); deleteTarget = null }) {
                    Text(stringResource(R.string.library_delete), color = StikColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.library_delete_cancel), color = StikColors.Muted)
                }
            },
        )
    }

    collectionAssignTarget?.let { target ->
        var selectedIds by remember(target.id) { mutableStateOf(target.collectionIds.toSet()) }
        AlertDialog(
            onDismissRequest = { collectionAssignTarget = null },
            containerColor = StikColors.Surface,
            title = { Text(stringResource(R.string.library_collections_btn), color = StikColors.Text) },
            text = {
                Column {
                    if (collections.isEmpty()) {
                        Text(stringResource(R.string.library_collection_empty), color = StikColors.Muted)
                    } else {
                        collections.forEach { col ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedIds = if (col.id in selectedIds) selectedIds - col.id else selectedIds + col.id
                                    },
                            ) {
                                Checkbox(
                                    checked = col.id in selectedIds,
                                    onCheckedChange = { checked ->
                                        selectedIds = if (checked) selectedIds + col.id else selectedIds - col.id
                                    },
                                )
                                Text(col.name, color = StikColors.Text)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.setEntryCollections(target.id, selectedIds.toList()); collectionAssignTarget = null }) {
                    Text(stringResource(R.string.library_save), color = StikColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { collectionAssignTarget = null }) {
                    Text(stringResource(R.string.library_delete_cancel), color = StikColors.Muted)
                }
            },
        )
    }
}

@Composable
private fun FilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 36.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(StikColors.Surface)
            .border(1.dp, if (selected) StikColors.Accent else StikColors.Border, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) StikColors.Accent else StikColors.Text, fontSize = 12.sp)
    }
}
