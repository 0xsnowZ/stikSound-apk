package app.stiksound.feature.whatsapp

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.stiksound.core.data.db.WhatsAppPackWithStickers
import app.stiksound.core.domain.Limits
import app.stiksound.core.ui.R
import app.stiksound.core.ui.theme.StikColors
import coil3.compose.rememberAsyncImagePainter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltViewModel
class WhatsAppPacksViewModel @Inject constructor(
    val repo: WhatsAppPackRepository,
) : ViewModel() {
    val packs: StateFlow<List<WhatsAppPackWithStickers>> = repo.packsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList(),
        )
}

@Composable
fun WhatsAppPacksDialog(
    pendingStickerWebp: ByteArray? = null,
    pendingStickerAnimated: Boolean = false,
    onDismiss: () -> Unit,
    viewModel: WhatsAppPacksViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val packs by viewModel.packs.collectAsStateWithLifecycle()

    var createDialogOpen by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(StikColors.Bg)
                .safeDrawingPadding()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.wa_packs_menu),
                    color = StikColors.Text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(
                        onClick = { createDialogOpen = true },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(StikColors.Accent),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.wa_pack_new), tint = StikColors.OnAccent)
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(StikColors.Surface),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close), tint = StikColors.Text)
                    }
                }
            }

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    color = StikColors.Accent,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(StikColors.Surface)
                        .padding(10.dp),
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(packs, key = { it.pack.packId }) { item ->
                    val pack = item.pack
                    val count = item.stickers.size
                    val canAddPending = pendingStickerWebp != null && pack.animated == pendingStickerAnimated && count < Limits.MAX_WHATSAPP_PACK_STICKERS
                    val packDir = viewModel.repo.getPackDir(pack.packId)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(StikColors.Surface)
                            .border(1.dp, StikColors.Border, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pack.name, color = StikColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text(
                                    text = "${pack.publisher} · ${stringResource(if (pack.animated) R.string.wa_pack_animated_tag else R.string.wa_pack_static_tag)} · $count/${Limits.MAX_WHATSAPP_PACK_STICKERS}",
                                    color = StikColors.Muted,
                                    fontSize = 12.sp,
                                )
                            }
                            IconButton(
                                onClick = { scope.launch { viewModel.repo.deletePack(pack.packId) } },
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.library_delete), tint = StikColors.Muted)
                            }
                        }

                        if (item.stickers.isNotEmpty()) {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(5),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(((item.stickers.size + 4) / 5 * 64).coerceAtMost(200).dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(item.stickers, key = { it.id }) { stk ->
                                    Box(
                                        modifier = Modifier
                                            .aspectRatio(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(StikColors.Bg)
                                            .clickable {
                                                scope.launch { viewModel.repo.removeSticker(pack.packId, stk.id) }
                                            },
                                    ) {
                                        Image(
                                            painter = rememberAsyncImagePainter(File(packDir, stk.fileName)),
                                            contentDescription = null,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (canAddPending) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 44.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(StikColors.Bg)
                                        .border(1.dp, StikColors.Accent, RoundedCornerShape(999.dp))
                                        .clickable {
                                            scope.launch {
                                                runCatching { viewModel.repo.addStickerToPack(pack.packId, pendingStickerWebp!!) }
                                                    .onSuccess { statusMessage = "Added to ${pack.name}" }
                                                    .onFailure { statusMessage = it.message }
                                            }
                                        }
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(stringResource(R.string.wa_add_to_pack), color = StikColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            val readyToInstall = count >= Limits.MIN_WHATSAPP_PACK_STICKERS
                            val canQuickPad = count in 1 until Limits.MIN_WHATSAPP_PACK_STICKERS
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 44.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (readyToInstall || canQuickPad) StikColors.Accent else StikColors.Bg)
                                    .clickable(enabled = readyToInstall || canQuickPad) {
                                        scope.launch {
                                            val prepared = runCatching {
                                                if (readyToInstall) item else viewModel.repo.padPackToMinimum(pack.packId)
                                            }.getOrElse { err ->
                                                statusMessage = err.message
                                                null
                                            } ?: return@launch
                                            val intent = runCatching { viewModel.repo.buildInstallIntent(prepared) }.getOrNull()
                                            if (intent != null) {
                                                context.startActivity(intent)
                                            } else {
                                                statusMessage = context.getString(R.string.wa_not_installed)
                                            }
                                        }
                                    }
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = when {
                                        readyToInstall -> stringResource(R.string.wa_install_pack)
                                        canQuickPad -> stringResource(R.string.wa_pack_install_autofill)
                                        else -> stringResource(R.string.wa_pack_need_three).replace("{count}", count.toString())
                                    },
                                    color = if (readyToInstall || canQuickPad) StikColors.OnAccent else StikColors.Muted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (createDialogOpen) {
        var name by remember { mutableStateOf("StikSound Pack") }
        var author by remember { mutableStateOf("StikSound") }
        var animated by remember { mutableStateOf(pendingStickerAnimated) }

        AlertDialog(
            onDismissRequest = { createDialogOpen = false },
            containerColor = StikColors.Surface,
            titleContentColor = StikColors.Text,
            textContentColor = StikColors.Text,
            title = { Text(stringResource(R.string.wa_pack_new)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.wa_pack_name_hint)) },
                    )
                    OutlinedTextField(
                        value = author,
                        onValueChange = { author = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.wa_pack_author_hint)) },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(false to R.string.wa_pack_static_tag, true to R.string.wa_pack_animated_tag).forEach { (isAnim, labelRes) ->
                            val selected = animated == isAnim
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 40.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (selected) StikColors.Accent else StikColors.Bg)
                                    .clickable { animated = isAnim },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    stringResource(labelRes),
                                    color = if (selected) StikColors.OnAccent else StikColors.Text,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            val created = viewModel.repo.createPack(name, author, animated)
                            if (pendingStickerWebp != null && pendingStickerAnimated == animated) {
                                runCatching { viewModel.repo.addStickerToPack(created.packId, pendingStickerWebp) }
                            }
                            createDialogOpen = false
                        }
                    },
                ) {
                    Text(stringResource(R.string.library_save), color = StikColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { createDialogOpen = false }) {
                    Text(stringResource(R.string.close), color = StikColors.Muted)
                }
            },
        )
    }
}
