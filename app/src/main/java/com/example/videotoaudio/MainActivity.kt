package com.example.videotoaudio

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import com.example.videotoaudio.ui.CreateMediaDocument
import com.example.videotoaudio.ui.HomeScreen
import com.example.videotoaudio.ui.JobDialog
import com.example.videotoaudio.ui.LibraryScreen
import com.example.videotoaudio.ui.MergeScreen
import com.example.videotoaudio.ui.SettingsScreen
import com.example.videotoaudio.ui.TagEditorScreen
import com.example.videotoaudio.ui.TrimScreen
import com.example.videotoaudio.ui.clearFocusOnTapOutside
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.platform.LocalFocusManager

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleShareIntent(intent)
        setContent { AppTheme { App(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // 다른 앱에서 파일을 지우거나 옮겼을 수 있으므로 다시 읽는다
        vm.refresh()
    }

    /** 다른 앱에서 '공유'로 보낸 영상/오디오 → 무엇을 할지 묻는다 */
    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return
        vm.receive(uri)
    }
}

private fun titleOf(screen: Screen) = when (screen) {
    Screen.HOME -> "미디어 편집기"
    Screen.TRIM -> "자르기"
    Screen.MERGE -> "붙이기"
    Screen.TAGS -> "태그 편집"
    Screen.LIBRARY -> "라이브러리"
    Screen.SETTINGS -> "설정"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(vm: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    // 매번 지정일 때 결과물 저장 위치 선택 창
    val saveAs = rememberLauncherForActivityResult(CreateMediaDocument()) { vm.finishSaveAs(it) }
    val pending = vm.pendingSaveAs
    LaunchedEffect(pending) {
        if (pending != null && !vm.saveAsShown) {
            vm.saveAsShown = true
            saveAs.launch(pending)
        }
    }

    val screen = vm.screen
    BackHandler(enabled = vm.stack.size > 1 && screen != Screen.TAGS) { vm.back() }

    val focus = LocalFocusManager.current
    // 입력란 밖을 누르면 입력을 확정하고 키보드를 내린다
    Box(Modifier.fillMaxSize().clearFocusOnTapOutside(focus)) {
        val tagTarget = vm.tagTarget
        if (screen == Screen.TAGS && tagTarget != null) {
            TagEditorScreen(vm, tagTarget)
        } else {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(titleOf(screen)) },
                        navigationIcon = {
                            if (vm.stack.size > 1) {
                                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") }
                            }
                        },
                        actions = {
                            if (screen == Screen.HOME) {
                                IconButton(onClick = { vm.open(Screen.SETTINGS) }) { Icon(Icons.Default.Settings, "설정") }
                            }
                        },
                    )
                },
            ) { padding ->
                // 키보드가 열리면 그만큼 내용 영역을 줄여, 아래쪽 입력란도 스크롤로 보이게 한다
                Surface(Modifier.padding(padding).consumeWindowInsets(padding).imePadding()) {
                    when (screen) {
                        Screen.HOME, Screen.TAGS -> HomeScreen(vm)
                        Screen.TRIM -> TrimScreen(vm)
                        Screen.MERGE -> MergeScreen(vm)
                        Screen.LIBRARY -> LibraryScreen(vm)
                        Screen.SETTINGS -> SettingsScreen(vm)
                    }
                }
            }
        }

        SnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp),
        )
    }

    vm.job?.let { JobDialog(it, onCancel = vm::cancelJob) }

    // 저장 위치 창을 취소했을 때: 결과물을 버릴지 다시 저장할지
    vm.unsavedResult?.let { req ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("저장하지 않았습니다") },
            text = { Text("'${req.file.name}' 결과물을 저장하지 않으면 사라집니다.") },
            confirmButton = { TextButton(onClick = vm::retrySave) { Text("저장 위치 고르기") } },
            dismissButton = { TextButton(onClick = vm::discardResult) { Text("버리기", color = MaterialTheme.colorScheme.error) } },
        )
    }

    // 공유로 받은 파일
    vm.incoming?.let { media ->
        AlertDialog(
            onDismissRequest = { vm.incoming = null },
            title = { Text(media.entry.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    @Composable
                    fun option(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, action: () -> Unit) =
                        ListItem(
                            headlineContent = { Text(label) },
                            leadingContent = { Icon(icon, null) },
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { vm.incoming = null; action() },
                        )
                    option("자르기", Icons.Default.ContentCut) { vm.openTrim(media) }
                    option("태그 편집", Icons.Default.Sell) { vm.openTags(media) }
                    if (media.isVideo) option("오디오로 변환", Icons.Default.AudioFile) { vm.openTrim(media, toAudio = true) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { vm.incoming = null }) { Text("닫기") } },
        )
    }
}

@Composable
private fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = Color(0xFFC9BFFF), primaryContainer = Color(0xFF4527A0))
        else -> lightColorScheme(primary = Color(0xFF5B3CC4), primaryContainer = Color(0xFFE6DEFF))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
