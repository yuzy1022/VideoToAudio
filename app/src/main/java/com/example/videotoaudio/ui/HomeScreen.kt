package com.example.videotoaudio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.videotoaudio.BuildConfig
import com.example.videotoaudio.MainViewModel
import com.example.videotoaudio.Screen
import com.example.videotoaudio.data.AppSettings
import com.example.videotoaudio.data.EditSaveSetting
import com.example.videotoaudio.data.FolderMode
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/** 큰 메뉴 카드 */
@Composable
fun MenuCard(
    icon: ImageVector,
    title: String,
    description: String,
    container: Color = MaterialTheme.colorScheme.secondaryContainer,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container),
        shape = RoundedCornerShape(20.dp),
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(40.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(description, style = MaterialTheme.typography.bodyMedium)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
        }
    }
}

@Composable
fun HomeScreen(vm: MainViewModel) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MenuCard(
            Icons.Default.ContentCut, "미디어 편집", "영상·오디오 자르기, 붙이기, 태그 편집",
            MaterialTheme.colorScheme.primaryContainer,
        ) { vm.open(Screen.EDIT) }
        MenuCard(
            Icons.Default.AudioFile, "변환", "영상 → 오디오 (M4A·MP3·FLAC·WAV)",
            MaterialTheme.colorScheme.tertiaryContainer,
        ) { vm.open(Screen.CONVERT) }
        MenuCard(
            Icons.Default.LibraryMusic, "라이브러리", "최근 작업한 파일과 추가한 파일",
        ) { vm.open(Screen.LIBRARY) }

        // 저장 설정 요약
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(), border = CardDefaults.outlinedCardBorder()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (vm.autoFolder != null) "자동 저장: ${AppSettings.folderLabel(vm.autoFolder)}"
                        else "저장할 때마다 위치를 고릅니다",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (vm.folderMode == FolderMode.DEFAULT && !vm.folderUsable) {
                    HintText("기본 저장 폴더에 접근할 수 없습니다. 설정에서 다시 지정하세요.", MaterialTheme.colorScheme.error)
                } else if (vm.autoFolder == null) {
                    HintText("설정에서 기본 저장 폴더를 지정하면 작업이 끝날 때 자동으로 저장됩니다.")
                }
                TextButton(onClick = { vm.open(Screen.SETTINGS) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                    Text("설정 열기")
                }
            }
        }
    }
}

/** 편집 메뉴: 자르기 / 붙이기 / 태그 편집 */
@Composable
fun EditHubScreen(vm: MainViewModel) {
    val scope = rememberCoroutineScope()
    val pickForTags = rememberMediaPicker(vm, "태그를 편집할 파일") { list ->
        scope.launch { vm.openMedia(list.first())?.let(vm::openTags) }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MenuCard(Icons.Default.ContentCut, "자르기", "원하는 구간만 남기거나, 구간을 잘라내고 앞뒤 잇기") {
            vm.openTrim(null)
        }
        MenuCard(Icons.Default.MergeType, "붙이기", "여러 영상 또는 여러 오디오를 순서대로 이어 붙이기") {
            vm.open(Screen.MERGE)
        }
        MenuCard(Icons.Default.Sell, "태그 편집", "제목·아티스트·앨범·커버 이미지 등 (MP3·M4A·FLAC·MP4 …)") {
            pickForTags(MediaKind.ANY)
        }
        HintText("영상: MP4·MOV·MKV·WEBM 등을 열 수 있고, 결과는 MP4로 저장됩니다. 태그 편집은 MP4·M4V·MOV 영상만 가능합니다.")
    }
}

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(vm::setDefaultFolder)
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Section("저장 위치") {
            Choice(
                selected = vm.folderMode == FolderMode.DEFAULT,
                title = "기본 저장 폴더에 자동 저장",
                description = "작업이 끝나면 아래 폴더에 바로 저장합니다. 라이브러리에도 이 폴더의 파일이 보입니다.",
            ) {
                if (vm.folderUri != null && vm.folderUsable) vm.selectFolderMode(FolderMode.DEFAULT)
                else pickFolder.launch(vm.folderUri)
            }
            Row(Modifier.padding(start = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(AppSettings.folderLabel(vm.folderUri), style = MaterialTheme.typography.bodyMedium)
                    if (vm.folderUri != null && !vm.folderUsable) {
                        HintText("이 폴더에 접근할 수 없습니다. 다시 지정하세요.", MaterialTheme.colorScheme.error)
                    }
                }
                OutlinedButton(onClick = { pickFolder.launch(vm.folderUri) }) {
                    Text(if (vm.folderUri == null) "폴더 지정" else "변경")
                }
            }
            Choice(
                selected = vm.folderMode == FolderMode.ASK,
                title = "매번 지정",
                description = "작업할 때마다 저장할 폴더와 이름을 고릅니다.",
            ) { vm.selectFolderMode(FolderMode.ASK) }
        }

        Section("편집 결과 저장 방법") {
            HintText("자르기·태그 편집을 마쳤을 때 적용됩니다.")
            Choice(vm.editSave == EditSaveSetting.NEW_FILE, "새 파일로 저장", "원본은 그대로 두고 결과를 새 파일로 저장합니다.") {
                vm.selectEditSave(EditSaveSetting.NEW_FILE)
            }
            Choice(
                vm.editSave == EditSaveSetting.OVERWRITE, "원본 덮어쓰기",
                "결과로 원본 파일을 바꿉니다. 덮어쓸 수 없는 파일(읽기 전용, 다른 형식으로 저장)은 새 파일로 저장합니다.",
            ) { vm.selectEditSave(EditSaveSetting.OVERWRITE) }
            Choice(vm.editSave == EditSaveSetting.ASK, "매번 지정", "편집 화면에서 그때그때 고릅니다.") {
                vm.selectEditSave(EditSaveSetting.ASK)
            }
        }

        Section("앱 정보") {
            Text("미디어 편집기 ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
            HintText("MP3 인코딩에 LAME(LGPL)을 사용합니다.")
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Choice(selected: Boolean, title: String, description: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected, onClick = null, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f).padding(top = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            HintText(description)
        }
    }
}
