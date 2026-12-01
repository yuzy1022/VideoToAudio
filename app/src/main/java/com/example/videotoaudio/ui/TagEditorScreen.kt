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
import com.example.videotoaudio.EditSource
import com.example.videotoaudio.MainViewModel
import com.example.videotoaudio.SaveMode
import com.example.videotoaudio.data.AudioLibrary
import com.example.videotoaudio.data.AudioTags
import com.example.videotoaudio.data.TagManager
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagEditorScreen(vm: MainViewModel, source: EditSource, onClose: () -> Unit) {
    val file = source.file
    val scope = rememberCoroutineScope()
    var saveDialog by remember { mutableStateOf(false) }
    var original by remember(file) { mutableStateOf<AudioTags?>(null) }
    var tags by remember(file) { mutableStateOf(AudioTags()) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }

    LaunchedEffect(file) {
        if (!TagManager.isSupported(file)) {
            error = "${file.extension.uppercase()} 형식은 태그 편집을 지원하지 않습니다.\n" +
                "편집 탭에서 M4A·MP3 등으로 다시 저장한 뒤 편집하세요."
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
                title = { Text("태그·썸네일 편집") },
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
                    file.name + if (source.isDevice) " · 기기 파일" else " · 라이브러리",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )

                // 커버 이미지
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val bmp = remember(tags.cover) { tags.cover?.let { AudioLibrary.decodeThumbnail(it, 400) } }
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
                Spacer(Modifier.height(4.dp))

                Field("제목", tags.title) { tags = tags.copy(title = it) }
                Field("아티스트", tags.artist) { tags = tags.copy(artist = it) }
                Field("앨범", tags.album) { tags = tags.copy(album = it) }
                Field("앨범 아티스트", tags.albumArtist) { tags = tags.copy(albumArtist = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field("장르", tags.genre, Modifier.weight(1f)) { tags = tags.copy(genre = it) }
                    Field("연도", tags.year, Modifier.weight(0.6f), KeyboardType.Number) { tags = tags.copy(year = it) }
                    Field("트랙", tags.track, Modifier.weight(0.5f), KeyboardType.Number) { tags = tags.copy(track = it) }
                }
                Field("작곡가", tags.composer) { tags = tags.copy(composer = it) }
                Field("코멘트", tags.comment, singleLine = false) { tags = tags.copy(comment = it) }
                Field("가사", tags.lyrics, singleLine = false, minLines = 4) { tags = tags.copy(lyrics = it) }
                Spacer(Modifier.height(32.dp))
            }
        }
    }

    if (saveDialog) {
        var mode by remember { mutableStateOf(SaveMode.OVERWRITE) }
        var name by remember { mutableStateOf("${file.nameWithoutExtension} (수정)") }
        AlertDialog(
            onDismissRequest = { saveDialog = false },
            title = { Text("저장") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SaveModeSelector(mode, { mode = it })
                    if (mode == SaveMode.NEW_FILE) {
                        OutlinedTextField(name, { name = it }, label = { Text("새 파일 이름") }, singleLine = true,
                            suffix = { Text(".${file.extension}") })
                    }
                    Text(
                        when {
                            mode == SaveMode.OVERWRITE && source.isDevice -> "기기에 있는 원본 파일에 바로 저장합니다."
                            mode == SaveMode.OVERWRITE -> "라이브러리의 이 파일에 바로 저장합니다."
                            source.isDevice -> "원본은 그대로 두고, 저장할 위치를 골라 새 파일로 저장합니다."
                            else -> "원본은 그대로 두고 라이브러리에 새 파일로 저장합니다."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    saveDialog = false
                    vm.saveTags(source, tags, mode, name.ifBlank { file.nameWithoutExtension }) { onClose() }
                }) { Text("저장") }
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
        modifier = modifier,
        label = { Text(label) },
        singleLine = singleLine,
        minLines = minLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
    )
}
