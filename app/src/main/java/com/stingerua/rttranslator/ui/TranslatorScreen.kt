package com.stingerua.rttranslator.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stingerua.rttranslator.ModelState
import com.stingerua.rttranslator.Phrase
import com.stingerua.rttranslator.R
import com.stingerua.rttranslator.TranslatorViewModel
import com.stingerua.rttranslator.UiState
import com.stingerua.rttranslator.net.PeerLink

private val Muted = Color(0xFF98A2B3)
private val MyBubble = Color(0xFF1B2A44)
private val PeerBubble = Color(0xFF20252E)
private val Online = Color(0xFF34C759)
private val Waiting = Color(0xFFFFB020)
private val Offline = Color(0xFFFF5A52)

@Composable
fun TranslatorScreen(viewModel: TranslatorViewModel) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val link by viewModel.linkState.collectAsStateWithLifecycle()
    var showIpDialog by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current

    val askMicrophone = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.toggleRecording() else viewModel.microphoneDenied()
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF7FAEFF))) {
        Surface(
            Modifier.fillMaxSize(),
            color = colorResource(R.color.app_background),
            contentColor = Color.White,
        ) {
            Column(Modifier.safeDrawingPadding()) {
                StatusBar(link) { showIpDialog = true }
                Notices(ui, link.sameApp, viewModel::downloadModel)
                Conversation(ui, Modifier.weight(1f))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    RecordButton(
                        recording = ui.recording,
                        enabled = ui.model == ModelState.READY,
                        onClick = {
                            val granted = ContextCompat.checkSelfPermission(
                                context, Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) viewModel.toggleRecording()
                            else askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
                        },
                    )
                }
            }
        }
        if (showIpDialog) {
            IpDialog(
                initial = viewModel.manualIp.orEmpty(),
                onDismiss = { showIpDialog = false },
                onSubmit = {
                    viewModel.setManualIp(it)
                    showIpDialog = false
                },
            )
        }
    }
}

@Composable
private fun StatusBar(link: PeerLink.State, onEnterIp: () -> Unit) {
    val peer = link.peerIp
    val (color, status) = when {
        peer != null -> Online to stringResource(R.string.status_connected, peer)
        link.localIp == null -> Offline to stringResource(R.string.status_no_wifi)
        else -> Waiting to stringResource(R.string.status_searching)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(status, fontSize = 16.sp)
            Text(
                stringResource(R.string.my_ip, link.localIp ?: stringResource(R.string.ip_unknown)),
                fontSize = 14.sp,
                color = Muted,
            )
        }
        TextButton(onClick = onEnterIp) { Text(stringResource(R.string.enter_ip)) }
    }
}

@Composable
private fun Notices(ui: UiState, sameApp: Boolean, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (ui.model) {
            ModelState.DOWNLOADING -> {
                Text(stringResource(R.string.model_downloading), fontSize = 14.sp, color = Muted)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            ModelState.FAILED -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.model_failed),
                    Modifier.weight(1f),
                    fontSize = 14.sp,
                    color = Offline,
                )
                TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
            }
            ModelState.READY -> Unit
        }
        if (sameApp) {
            Text(stringResource(R.string.err_same_app), fontSize = 14.sp, color = Offline)
        }
        ui.notice?.let { Text(stringResource(it), fontSize = 14.sp, color = Waiting) }
    }
}

@Composable
private fun Conversation(ui: UiState, modifier: Modifier) {
    if (ui.phrases.isEmpty() && ui.myLive.isEmpty() && ui.peerLive.isEmpty()) {
        Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.empty_hint),
                fontSize = 20.sp,
                color = Muted,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    val list = rememberLazyListState()
    LaunchedEffect(ui.phrases.lastOrNull()?.id, ui.myLive, ui.peerLive) {
        // Не мешаем, если пользователь отлистал историю назад.
        if (list.firstVisibleItemIndex <= 3) list.scrollToItem(0)
    }
    LazyColumn(
        modifier.fillMaxWidth(),
        state = list,
        reverseLayout = true,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
    ) {
        if (ui.myLive.isNotEmpty()) item(key = "my-live") { LiveText(ui.myLive, mine = true) }
        if (ui.peerLive.isNotEmpty()) item(key = "peer-live") { LiveText(ui.peerLive, mine = false) }
        items(ui.phrases.asReversed(), key = { it.id }) { Bubble(it) }
    }
}

@Composable
private fun LiveText(text: String, mine: Boolean) {
    Text(
        "$text…",
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        fontSize = 24.sp,
        lineHeight = 30.sp,
        color = if (mine) Color(0xFF9CC0FF) else Color.White,
        textAlign = if (mine) TextAlign.End else TextAlign.Start,
    )
}

@Composable
private fun Bubble(phrase: Phrase) {
    Box(
        Modifier.fillMaxWidth(),
        contentAlignment = if (phrase.mine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Column(
            Modifier
                .widthIn(max = 320.dp)
                .background(if (phrase.mine) MyBubble else PeerBubble, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(phrase.text, fontSize = 18.sp, lineHeight = 24.sp)
            if (phrase.secondary.isNotEmpty()) {
                Text(phrase.secondary, fontSize = 14.sp, lineHeight = 19.sp, color = Muted)
            }
        }
    }
}

@Composable
private fun IpDialog(initial: String, onDismiss: () -> Unit, onSubmit: (String?) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    val valid = isIpv4(text.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ip_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.ip_dialog_hint))
                OutlinedTextField(
                    value = text,
                    // На некоторых цифровых клавиатурах вместо точки запятая.
                    onValueChange = { text = it.replace(',', '.') },
                    singleLine = true,
                    placeholder = { Text("192.168.1.25") },
                    isError = text.isNotBlank() && !valid,
                    supportingText = {
                        if (text.isNotBlank() && !valid) Text(stringResource(R.string.ip_invalid))
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onSubmit(text.trim()) }) {
                Text(stringResource(R.string.connect))
            }
        },
        dismissButton = {
            Row {
                if (initial.isNotEmpty()) {
                    TextButton(onClick = { onSubmit(null) }) {
                        Text(stringResource(R.string.clear_ip))
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

private fun isIpv4(text: String): Boolean {
    val parts = text.split('.')
    return parts.size == 4 && parts.all { part ->
        part.length in 1..3 && part.all { it in '0'..'9' } && part.toInt() <= 255
    }
}
