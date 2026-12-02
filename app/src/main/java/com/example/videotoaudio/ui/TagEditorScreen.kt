package com.example.videotoaudio.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.HideImage
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Slider
import androidx.compose.runtime.mutableFloatStateOf
import com.example.videotoaudio.MainViewModel
import com.example.videotoaudio.SaveMode
import com.example.videotoaudio.TagTarget
import com.example.videotoaudio.data.MediaFiles
import com.example.videotoaudio.data.AudioTags
import com.example.videotoaudio.data.TagManager
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagEditorScreen(vm: MainViewModel, target: TagTarget) {
    val file = target.work
    val media = target.media
    val isVideo = media.isVideo
    val onClose = vm::closeTags
    val scope = rememberCoroutineScope()
    var saveDialog by remember { mutableStateOf(false) }
    var original by remember(file) { mutableStateOf<AudioTags?>(null) }
    var tags by remember(file) { mutableStateOf(AudioTags()) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }

    LaunchedEffect(file) {
        if (!TagManager.isSupported(file)) {
            error = "${file.extension.uppercase()} 형식은 태그 편집을 지원하지 않습니다.\n" +
                "자르기에서 M4A·MP3·MP4 등으로 다시 저장한 뒤 편집하세요."
            return@LaunchedEffect
        }
        try {
            val t = vm.readTags(file)
            original = t
            tags = t
        } catch (e: Exception) {
            error = "태그를 읽을 수 없습니다: ${e.message}"
        }
    }

    val changed = original != null && tags.withoutCover() != original!!.withoutCover() ||
        (original != null && !(tags.cover contentEqualsNullable original!!.cover))
    val tryClose = { if (changed) confirmDiscard = true else onClose() }
    BackHandler(onBack = tryClose)

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val jpeg = vm.loadCoverImage(uri)
            if (jpeg != null) tags = tags.copy(cover = jpeg, coverMime = "image/jpeg")
            else vm.toast("이미지를 불러올 수 없습니다")
        }
    }
    val launchPicker = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isVideo) "영상 태그 편집" else "태그·썸네일 편집") },
                navigationIcon = {
                    IconButton(onClick = tryClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") }
                },
                actions = {
                    IconButton(
                        onClick = { saveDialog = true },
                        enabled = original != null,
                    ) { Icon(Icons.Default.Check, "저장") }
                },
            )
        },
    ) { padding ->
        when {
            error != null -> Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), Alignment.Center) {
                Text(error!!, color = MaterialTheme.colorScheme.error)
            }

            original == null -> Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                CircularProgressIndicator()
            }

            else -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    media.entry.name + if (media.entry.canWrite) "" else " · 읽기 전용 (새 파일로 저장)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )

                // 커버 이미지
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val bmp = remember(tags.cover) { tags.cover?.let { MediaFiles.decodeThumbnail(it, 400) } }
                    Box(
                        Modifier
                            .size(140.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable(onClick = launchPicker),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bmp != null) Image(bmp.asImageBitmap(), "커버", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else Icon(Icons.Default.Image, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
                    }
                    Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = launchPicker) {
                            Icon(Icons.Default.AddPhotoAlternate, null)
                            Text(if (tags.cover == null) "  이미지 추가" else "  이미지 변경")
                        }
                        if (tags.cover != null) {
                            OutlinedButton(onClick = { tags = tags.copy(cover = null, coverMime = null) }) {
                                Icon(Icons.Default.HideImage, null)
                                Text("  이미지 제거")
                            }
                        }
                    }
                }
                if (isVideo && media.meta.durationMs > 0) {
                    // 영상의 한 장면을 커버(썸네일)로
                    var at by remember { mutableFloatStateOf(media.meta.durationMs / 10f) }
                    Text("영상 장면을 커버로: ${formatTime(at.toLong())}", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Slider(at, { at = it }, Modifier.weight(1f), valueRange = 0f..media.meta.durationMs.toFloat())
                        OutlinedButton(onClick = {
                            scope.launch {
                                val jpeg = vm.frameCover(media.uri, at.toLong())
                                if (jpeg != null) tags = tags.copy(cover = jpeg, coverMime = "image/jpeg")
                                else vm.toast("장면을 가져올 수 없습니다")
                            }
                        }) {
                            Icon(Icons.Default.Movie, null)
                            Text(" 이 장면")
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))

                Field("제목", tags.title) { tags = tags.copy(title = it) }
                Field("아티스트", tags.artist) { tags = tags.copy(artist = it) }
                Field("앨범", tags.album) { tags = tags.copy(album = it) }
                if (!isVideo) Field("앨범 아티스트", tags.albumArtist) { tags = tags.copy(albumArtist = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field("장르", tags.genre, Modifier.weight(1f)) { tags = tags.copy(genre = it) }
                    Field("연도", tags.year, Modifier.weight(0.6f), KeyboardType.Number) { tags = tags.copy(year = it) }
                    if (!isVideo) Field("트랙", tags.track, Modifier.weight(0.5f), KeyboardType.Number) { tags = tags.copy(track = it) }
                }
                if (!isVideo) Field("작곡가", tags.composer) { tags = tags.copy(composer = it) }
                Field(if (isVideo) "설명 (코멘트)" else "코멘트", tags.comment, singleLine = false) { tags = tags.copy(comment = it) }
                if (!isVideo) Field("가사", tags.lyrics, singleLine = false, minLines = 4) { tags = tags.copy(lyrics = it) }
                Spacer(Modifier.height(32.dp))
            }
        }
    }

    if (saveDialog) {
        var asked by remember { mutableStateOf(SaveMode.NEW_FILE) }
        var name by remember { mutableStateOf("${media.entry.baseName} (수정)") }
        val choice = resolveSaveMode(vm, media, file.extension, asked)
        AlertDialog(
            onDismissRequest = { saveDialog = false },
            title = { Text("저장") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SaveModeSection(vm, media, file.extension, asked, media.entry.canWrite) { asked = it }
                    if (choice.mode == SaveMode.NEW_FILE) {
                        OutlinedTextField(name, { name = it }, label = { Text("새 파일 이름") }, singleLine = true,
                            suffix = { Text(".${file.extension}") })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    saveDialog = false
                    vm.saveTags(target, tags, choice.mode, name.ifBlank { media.entry.baseName })
                }) {
                    Text(
                        if (choice.mode == SaveMode.OVERWRITE) "원본에 저장" else "새 파일로 저장",
                        color = if (choice.mode == SaveMode.OVERWRITE) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified,
                    )
                }
            },
            dismissButton = { TextButton(onClick = { saveDialog = false }) { Text("취소") } },
        )
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("변경 사항 버리기") },
            text = { Text("저장하지 않은 변경 사항이 있습니다. 나가시겠어요?") },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; onClose() }) { Text("나가기") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("계속 편집") } },
        )
    }
}

private fun AudioTags.withoutCover() = copy(cover = null, coverMime = null)

private infix fun ByteArray?.contentEqualsNullable(other: ByteArray?) =
    if (this == null || other == null) this === other else contentEquals(other)

@Composable
private fun Field(
    label: String,
    value: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    minLines: Int = 1,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.focusArea(),
        label = { Text(label) },
        singleLine = singleLine,
        minLines = minLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
    )
}
