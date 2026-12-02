package app.stiksound.feature.editor

import android.content.Intent
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.LocaleListCompat
import app.stiksound.core.domain.ExportProfileId
import app.stiksound.core.network.MyInstantsSearchResult
import app.stiksound.core.network.SocialUrlPolicy
import app.stiksound.core.ui.R
import app.stiksound.core.ui.theme.StikColors

private val SUPPORTED_LANGUAGES = listOf(
    "es" to "Español",
    "en" to "English",
    "pt" to "Português",
    "fr" to "Français",
    "de" to "Deutsch",
    "it" to "Italiano",
    "ru" to "Русский",
    "zh" to "中文",
    "ar" to "العربية",
)

@Composable
fun MyInstantsSearchDialog(
    results: List<MyInstantsSearchResult>,
    searching: Boolean,
    onSearch: (String) -> Unit,
    onSelectResult: (MyInstantsSearchResult) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StikColors.Surface,
        titleContentColor = StikColors.Text,
        textContentColor = StikColors.Text,
        title = { Text(stringResource(R.string.audio_search_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.audio_search_hint), fontSize = 13.sp) },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = query.isNotBlank() && !searching,
                        onClick = { onSearch(query.trim()) },
                    ) {
                        Text(stringResource(R.string.audio_search_btn), color = StikColors.Accent, fontWeight = FontWeight.Bold)
                    }
                }

                if (searching) {
                    Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = StikColors.Accent)
                    }
                } else if (results.isEmpty()) {
                    Text(stringResource(R.string.audio_search_empty), color = StikColors.Muted, fontSize = 12.sp)
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(results, key = { it.pageUrl }) { item ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(StikColors.Bg)
                                    .border(1.dp, StikColors.Border, RoundedCornerShape(10.dp))
                                    .clickable { onSelectResult(item) }
                                    .padding(10.dp),
                            ) {
                                Text(item.title, color = StikColors.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close), color = StikColors.Muted)
            }
        },
    )
}

@Composable
fun SocialImportDialog(
    onImportInstagramPhotoUrl: (String) -> Unit,
    onPickLocalVideo: () -> Unit,
    onDismiss: () -> Unit,
) {
    var urlText by remember { mutableStateOf("") }
    val platformHint = remember(urlText) { SocialUrlPolicy.detectPlatformHint(urlText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StikColors.Surface,
        titleContentColor = StikColors.Text,
        textContentColor = StikColors.Muted,
        title = { Text(stringResource(R.string.social_modal_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.social_play_note), fontSize = 12.sp)
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.social_url_placeholder), fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth(),
                )
                platformHint?.let { platform ->
                    Text(
                        text = stringResource(R.string.social_platform_detected)
                            .replace("{platform}", platform.wire.replaceFirstChar { c -> c.uppercase() }),
                        color = StikColors.Accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(StikColors.Bg)
                        .border(1.dp, StikColors.Border, RoundedCornerShape(999.dp))
                        .clickable { onDismiss(); onPickLocalVideo() }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.social_local_fallback_btn), color = StikColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = urlText.isNotBlank(),
                onClick = { onImportInstagramPhotoUrl(urlText.trim()); onDismiss() },
            ) {
                Text(stringResource(R.string.social_import_btn), color = StikColors.Accent, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.social_cancel_btn), color = StikColors.Muted)
            }
        },
    )
}

@Composable
fun ExportFormatDialog(
    activeProfile: ExportProfileId,
    isVideoJob: Boolean,
    isAnimatedSticker: Boolean,
    onSelect: (ExportProfileId) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = buildList {
        add(ExportProfileId.VIDEO_MP4 to R.string.format_mp4)
        if (isVideoJob || isAnimatedSticker) {
            add(ExportProfileId.ANIMATED_WEBP to R.string.download_fmt_animated_webp)
        }
        if (!isVideoJob) {
            add(ExportProfileId.SOUND_BUNDLE to R.string.format_bundle)
            if (!isAnimatedSticker) {
                add(ExportProfileId.STANDARD_WEBP to R.string.format_webp)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StikColors.Surface,
        titleContentColor = StikColors.Text,
        title = { Text(stringResource(R.string.menu_format)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { (profile, labelRes) ->
                    val selected = activeProfile == profile
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(StikColors.Bg)
                            .border(1.dp, if (selected) StikColors.Accent else StikColors.Border, RoundedCornerShape(10.dp))
                            .clickable { onSelect(profile); onDismiss() }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(
                            stringResource(labelRes),
                            color = if (selected) StikColors.Accent else StikColors.Text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Text(stringResource(R.string.download_whatsapp_note), color = StikColors.Muted, fontSize = 11.sp)
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close), color = StikColors.Muted)
            }
        },
    )
}

@Composable
fun LanguagePickerDialog(
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StikColors.Surface,
        titleContentColor = StikColors.Text,
        title = { Text(stringResource(R.string.menu_language)) },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(SUPPORTED_LANGUAGES) { (code, name) ->
                    val tag = if (code == "zh") "zh-CN" else code
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(StikColors.Bg)
                            .border(1.dp, StikColors.Border, RoundedCornerShape(10.dp))
                            .clickable {
                                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
                                onDismiss()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text("$name ($code)", color = StikColors.Text, fontSize = 14.sp)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close), color = StikColors.Muted)
            }
        },
    )
}

@Composable
fun AboutLicensesDialog(
    appVersion: String,
    allowFlavorUpdateCheck: Boolean,
    updateCheckEnabled: Boolean,
    onToggleUpdateCheck: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StikColors.Surface,
        titleContentColor = StikColors.Text,
        textContentColor = StikColors.Muted,
        title = { Text("${stringResource(R.string.app_name)} v$appVersion") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.about_subtitle), color = StikColors.Text, fontSize = 13.sp)
                Text(stringResource(R.string.about_rights), fontSize = 12.sp)
                Text(stringResource(R.string.about_license_line), fontSize = 12.sp)
                Text(stringResource(R.string.about_third_party_summary), fontSize = 11.sp)
                if (allowFlavorUpdateCheck) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.update_check_toggle), color = StikColors.Text, fontSize = 12.sp)
                        Switch(
                            checked = updateCheckEnabled,
                            onCheckedChange = onToggleUpdateCheck,
                            colors = SwitchDefaults.colors(checkedThumbColor = StikColors.OnAccent, checkedTrackColor = StikColors.Accent),
                        )
                    }
                }
                Text(
                    text = "https://github.com/SilverFeit/StikSound",
                    color = StikColors.Accent,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/SilverFeit/StikSound")))
                        }
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close), color = StikColors.Accent)
            }
        },
    )
}
