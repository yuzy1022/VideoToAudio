package com.example.videotoaudio

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.IntentCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import com.example.videotoaudio.ui.ConvertScreen
import com.example.videotoaudio.ui.CreateAudioDocument
import com.example.videotoaudio.ui.EditScreen
import com.example.videotoaudio.ui.JobDialog
import com.example.videotoaudio.ui.LibraryScreen
import com.example.videotoaudio.ui.TagEditorScreen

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

    /** 다른 앱에서 '공유'로 보낸 비디오/오디오 처리 */
    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return
        val type = intent.type ?: contentResolver.getType(uri) ?: ""
        when {
            type.startsWith("video/") -> { vm.tab = Tab.CONVERT; vm.selectVideo(uri) }
            type.startsWith("audio/") -> { vm.tab = Tab.LIBRARY; vm.importAudio(listOf(uri)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(vm: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    // 결과물을 기기에 저장할 때 저장 위치 선택 창
    val saveAs = rememberLauncherForActivityResult(CreateAudioDocument()) { vm.finishSaveAs(it) }
    val pending = vm.pendingSaveAs
    LaunchedEffect(pending) {
        if (pending != null && !vm.saveAsShown) {
            vm.saveAsShown = true
            saveAs.launch(pending)
        }
    }

    val tagTarget = vm.tagEditTarget
    Box(Modifier.fillMaxSize()) {
    if (tagTarget != null) {
        TagEditorScreen(vm, tagTarget) { vm.tagEditTarget = null }
    } else {
        Scaffold(
            topBar = {
                TopAppBar(title = {
                    Text(
                        when (vm.tab) {
                            Tab.LIBRARY -> "내 오디오"
                            Tab.CONVERT -> "비디오 → 오디오 변환"
                            Tab.EDIT -> "오디오 편집"
                        },
                    )
                })
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = vm.tab == Tab.LIBRARY, onClick = { vm.tab = Tab.LIBRARY },
                        icon = { Icon(Icons.Default.LibraryMusic, null) }, label = { Text("라이브러리") },
                    )
                    NavigationBarItem(
                        selected = vm.tab == Tab.CONVERT, onClick = { vm.tab = Tab.CONVERT },
                        icon = { Icon(Icons.Default.VideoFile, null) }, label = { Text("변환") },
                    )
                    NavigationBarItem(
                        selected = vm.tab == Tab.EDIT, onClick = { vm.tab = Tab.EDIT },
                        icon = { Icon(Icons.Default.ContentCut, null) }, label = { Text("편집") },
                    )
                }
            },
        ) { padding ->
            Surface(Modifier.padding(padding)) {
                when (vm.tab) {
                    Tab.LIBRARY -> LibraryScreen(vm)
                    Tab.CONVERT -> ConvertScreen(vm)
                    Tab.EDIT -> EditScreen(vm)
                }
            }
        }
    }

    // 태그 편집 화면에서도 메시지가 보이도록 최상단에 겹쳐 표시
    SnackbarHost(
        snackbar,
        Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp),
    )
    }

    vm.job?.let { JobDialog(it, onCancel = vm::cancelJob) }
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
