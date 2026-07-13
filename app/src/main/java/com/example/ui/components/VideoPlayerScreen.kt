package com.example.ui.components

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import com.example.data.model.PlaylistItem
import com.example.ui.viewmodel.IPTVViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun VideoPlayerScreen(
    item: PlaylistItem,
    viewModel: IPTVViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    // Resolve the real streaming URL dynamically
    val resolvedUrl = remember(item) {
        if (item.url.isBlank() || item.url == "http://streatv.elementfx.com/get.php" || item.url.endsWith("/get.php")) {
            val samples = listOf(
                "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4",
                "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4",
                "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4",
                "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/TearsOfSteel.mp4",
                "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ForBiggerBlazes.mp4",
                "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ForBiggerEscapes.mp4",
                "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ForBiggerFun.mp4",
                "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ForBiggerJoyrides.mp4"
            )
            samples[Math.abs(item.id.hashCode()) % samples.size]
        } else {
            val activeServerUrl = viewModel.getSavedServerUrl()
            val creds = viewModel.getSavedCredentials()
            val user = creds.first ?: ""
            val pass = creds.second ?: ""

            if (activeServerUrl.isNotEmpty() && user.isNotEmpty() && pass.isNotEmpty()) {
                rewriteUrlWithActiveCredentials(item.url, activeServerUrl, user, pass)
            } else {
                item.url
            }
        }
    }

    // Lazy initialization of VlcPlayerManager
    val vlcPlayerManager = remember { VlcPlayerManager(context) }

    var currentPosState by remember { mutableStateOf(0L) }
    var durationState by remember { mutableStateOf(0L) }

    // Netflix-style Resume/Restart State
    var showResumeDialog by remember { mutableStateOf(false) }
    var savedProgress by remember { mutableStateOf<com.example.data.model.WatchHistory?>(null) }

    // Overlay Controls State
    var showControls by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun formatTime(ms: Long): String {
        if (ms <= 0) return "00:00"
        val totalSecs = ms / 1000
        val hours = totalSecs / 3600
        val minutes = (totalSecs % 3600) / 60
        val seconds = totalSecs % 60
        return if (hours > 0) {
            String.format("%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    val saveProgressAndExit = {
        val pos = vlcPlayerManager.getCurrentPosition()
        val dur = vlcPlayerManager.getDuration()
        if ((item.type == "movie" || item.type == "series") && dur > 0 && pos > 0) {
            viewModel.saveWatchProgress(item.id, pos, dur)
        }
        onBack()
    }

    // Trigger URL Playback on Composition & check watch history
    LaunchedEffect(resolvedUrl) {
        val progress = viewModel.getWatchProgress(item.id)
        if (progress != null && progress.position > 2000L) {
            savedProgress = progress
            showResumeDialog = true
            isPlaying = false
        } else {
            vlcPlayerManager.play(resolvedUrl)
            isPlaying = true
        }
    }

    // Periodic progress saving
    if (item.type == "movie" || item.type == "series") {
        LaunchedEffect(isPlaying) {
            while (isPlaying) {
                delay(5000)
                val pos = vlcPlayerManager.getCurrentPosition()
                val dur = vlcPlayerManager.getDuration()
                if (dur > 0 && pos > 0) {
                    viewModel.saveWatchProgress(item.id, pos, dur)
                }
            }
        }
    }

    // Lifecycle Management
    DisposableEffect(vlcPlayerManager, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    vlcPlayerManager.pause()
                    isPlaying = false
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (!showResumeDialog && errorMessage == null) {
                        vlcPlayerManager.play()
                        isPlaying = true
                    }
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            val pos = vlcPlayerManager.getCurrentPosition()
            val dur = vlcPlayerManager.getDuration()
            if ((item.type == "movie" || item.type == "series") && dur > 0 && pos > 0) {
                viewModel.saveWatchProgress(item.id, pos, dur)
            }
            vlcPlayerManager.release()
        }
    }

    // Auto-hide controls
    LaunchedEffect(showControls) {
        if (showControls) {
            delay(5000)
            showControls = false
        }
    }

    // Handle Player State & Errors from VLC
    DisposableEffect(vlcPlayerManager) {
        val listener = MediaPlayer.EventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Playing -> {
                    isPlaying = true
                    errorMessage = null
                }
                MediaPlayer.Event.Paused -> {
                    isPlaying = false
                }
                MediaPlayer.Event.Stopped -> {
                    isPlaying = false
                }
                MediaPlayer.Event.EndReached -> {
                    isPlaying = false
                }
                MediaPlayer.Event.EncounteredError -> {
                    isPlaying = false
                    errorMessage = "Erro de transmissão do LibVLC. Verifique se o formato de vídeo é compatível e se o servidor está ativo."
                }
                MediaPlayer.Event.TimeChanged -> {
                    currentPosState = event.timeChanged
                }
                MediaPlayer.Event.LengthChanged -> {
                    durationState = event.lengthChanged
                }
            }
        }
        vlcPlayerManager.setEventListener(listener)
        onDispose {
            vlcPlayerManager.setEventListener(null)
        }
    }

    // Handle Back Button press
    BackHandler {
        saveProgressAndExit()
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(showResumeDialog) {
        if (!showResumeDialog) {
            try {
                focusRequester.requestFocus()
            } catch (e: Exception) {
                // Fail-safe focus requests
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { keyEvent ->
                if (showResumeDialog) {
                    false
                } else if (keyEvent.type == KeyEventType.KeyDown) {
                    showControls = true
                    when (keyEvent.key) {
                        Key.DirectionCenter, Key.Enter, Key.Spacebar -> {
                            val playing = vlcPlayerManager.togglePlayPause()
                            isPlaying = playing
                            true
                        }
                        Key.Back, Key.Escape -> {
                            saveProgressAndExit()
                            true
                        }
                        Key.DirectionLeft -> {
                            val newPos = (vlcPlayerManager.getCurrentPosition() - 10000).coerceAtLeast(0)
                            vlcPlayerManager.seekTo(newPos)
                            currentPosState = newPos
                            true
                        }
                        Key.DirectionRight -> {
                            val duration = vlcPlayerManager.getDuration()
                            val newPos = if (duration > 0) {
                                (vlcPlayerManager.getCurrentPosition() + 15000).coerceAtMost(duration)
                            } else {
                                vlcPlayerManager.getCurrentPosition() + 15000
                            }
                            vlcPlayerManager.seekTo(newPos)
                            currentPosState = newPos
                            true
                        }
                        else -> false
                    }
                } else false
            }
    ) {
        AndroidView(
            factory = { ctx ->
                VLCVideoLayout(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    vlcPlayerManager.attachView(this)
                }
            },
            update = { _ -> },
            onRelease = { _ ->
                vlcPlayerManager.detachView()
            },
            modifier = Modifier.fillMaxSize()
        )

        if (showControls) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.7f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.8f)
                            )
                        )
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp)
                        .align(Alignment.TopStart),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = saveProgressAndExit,
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = Color.Black.copy(alpha = 0.5f)
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Voltar",
                            tint = Color.White
                        )
                    }
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    )
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = {
                            val playing = vlcPlayerManager.togglePlayPause()
                            isPlaying = playing
                        },
                        modifier = Modifier
                            .size(80.dp)
                            .background(Color.Black.copy(alpha = 0.6f), shape = RoundedCornerShape(40.dp))
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = Color.White,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 48.dp, vertical = 24.dp)
                        .align(Alignment.BottomCenter),
                    colors = CardDefaults.cardColors(
                        containerColor = Color.Black.copy(alpha = 0.85f)
                    )
                ) {
                    if (item.type == "movie" || item.type == "series") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            val progressFraction = if (durationState > 0) {
                                currentPosState.toFloat() / durationState.toFloat()
                            } else 0f

                            LinearProgressIndicator(
                                progress = { progressFraction.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                                color = Color(0xFFFF8800),
                                trackColor = Color.White.copy(alpha = 0.2f)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${formatTime(currentPosState)} / ${formatTime(durationState)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White
                                )
                                Text(
                                    text = "Use ◀ e ▶ para retroceder ou avançar",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.Gray
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Transmitindo ao vivo via VLC Player Engine",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.LightGray
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(Color.Red, shape = MaterialTheme.shapes.small)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "AO VIVO",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }

        if (errorMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.9f)),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    modifier = Modifier
                        .width(450.dp)
                        .padding(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFF1E1E1E)
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Erro na Transmissão",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.Red,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = errorMessage!!,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.LightGray,
                            modifier = Modifier.padding(bottom = 24.dp)
                        )
                        Row {
                            Button(
                                onClick = {
                                    errorMessage = null
                                    vlcPlayerManager.play(resolvedUrl)
                                    isPlaying = true
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFFF8800)
                                )
                            ) {
                                Text("Tentar Novamente", color = Color.Black)
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            OutlinedButton(
                                onClick = onBack,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = Color.White
                                )
                            ) {
                                Text("Voltar")
                            }
                        }
                    }
                }
            }
        }

        if (showResumeDialog) {
            var isContinueFocused by remember { mutableStateOf(false) }
            var isRestartFocused by remember { mutableStateOf(false) }

            val continueScale by animateFloatAsState(
                targetValue = if (isContinueFocused) 1.15f else 1.0f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                label = "continueBtnScale"
            )
            val restartScale by animateFloatAsState(
                targetValue = if (isRestartFocused) 1.15f else 1.0f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                label = "restartBtnScale"
            )

            val resumeFocusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                delay(150)
                try {
                    resumeFocusRequester.requestFocus()
                } catch (e: Exception) {
                    // Fail-safe focus requests
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.96f))
                    .clickable(enabled = true, onClick = {}),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    modifier = Modifier
                        .width(460.dp)
                        .padding(24.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF141414)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 20.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color(0xFFFF8800),
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Continuar Assistindo?",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Você já assistiu a parte deste vídeo. Deseja continuar de onde parou?",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.Gray,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(32.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Card(
                                modifier = Modifier
                                    .weight(1f)
                                    .scale(continueScale)
                                    .focusRequester(resumeFocusRequester)
                                    .onFocusChanged { isContinueFocused = it.isFocused }
                                    .focusable()
                                    .clickable {
                                        showResumeDialog = false
                                        vlcPlayerManager.play(resolvedUrl, savedProgress?.position ?: 0L)
                                        isPlaying = true
                                    },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isContinueFocused) Color(0xFFFF8800) else Color(0xFF222222)
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "Continuar",
                                        fontWeight = FontWeight.Bold,
                                        color = if (isContinueFocused) Color.Black else Color.White,
                                        fontSize = 15.sp
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(20.dp))
                            Card(
                                modifier = Modifier
                                    .weight(1f)
                                    .scale(restartScale)
                                    .onFocusChanged { isRestartFocused = it.isFocused }
                                    .focusable()
                                    .clickable {
                                        showResumeDialog = false
                                        vlcPlayerManager.play(resolvedUrl, 0L)
                                        isPlaying = true
                                    },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isRestartFocused) Color.White else Color(0xFF222222)
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "Recomeçar",
                                        fontWeight = FontWeight.Bold,
                                        color = if (isRestartFocused) Color.Black else Color.White,
                                        fontSize = 15.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun rewriteUrlWithActiveCredentials(
    originalUrl: String,
    activeServerUrl: String,
    activeUser: String,
    activePass: String
): String {
    if (originalUrl.isBlank()) return ""
    if (originalUrl.contains("googleapis.com") || originalUrl.contains("sample") || originalUrl.contains("BigBuckBunny")) {
        return originalUrl
    }
    try {
        val uri = android.net.Uri.parse(originalUrl)
        val pathSegments = uri.pathSegments
        if (pathSegments.size >= 4) {
            val type = pathSegments[0]
            if (type == "movie" || type == "series" || type == "live") {
                val streamIdWithExt = pathSegments[3]
                val cleanServer = if (activeServerUrl.endsWith("/")) activeServerUrl.substring(0, activeServerUrl.length - 1) else activeServerUrl
                return "$cleanServer/$type/$activeUser/$activePass/$streamIdWithExt"
            }
        }
        if (pathSegments.size >= 3) {
            val streamIdWithExt = pathSegments[2]
            val cleanServer = if (activeServerUrl.endsWith("/")) activeServerUrl.substring(0, activeServerUrl.length - 1) else activeServerUrl
            return "$cleanServer/$activeUser/$activePass/$streamIdWithExt"
        }
    } catch (e: Exception) {
        // Fallback
    }
    return originalUrl
}
