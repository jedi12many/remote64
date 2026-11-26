package com.remote64

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Blue = Color(0xFF352879)
private val LightBlue = Color(0xFF6C5EB5)
private val Ink = Color(0xFFB8B0F0)
private val Mono = FontFamily.Monospace

/** Holds a few bitmaps so the one on screen is never the one being written. */
private class FrameBuffers {
    private val bitmaps = arrayOfNulls<Bitmap>(3)
    private var next = 0

    fun fill(pixels: IntArray, width: Int, height: Int): ImageBitmap {
        val i = next
        next = (next + 1) % bitmaps.size
        var bmp = bitmaps[i]
        if (bmp == null || bmp.width != width || bmp.height != height) {
            bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmaps[i] = bmp
        }
        bmp!!.setPixels(pixels, 0, width, 0, 0, width, height)
        return bmp.asImageBitmap()
    }
}

/** Shows the C64U's video output, live, using its VIC video stream. */
@Composable
fun LiveScreen(client: UltimateClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    var status by remember { mutableStateOf("Starting video stream…") }
    var fps by remember { mutableStateOf(0) }
    var soundOn by remember { mutableStateOf(false) }
    var audio by remember { mutableStateOf<AudioPlayer?>(null) }
    var destinationIp by remember { mutableStateOf<String?>(null) }

    val buffers = remember { FrameBuffers() }
    val assembler = remember { VideoFrameAssembler { px, w, h -> frame = buffers.fill(px, w, h) } }
    val video = remember {
        UdpReceiver(VideoFrameAssembler.VIDEO_PORT, "video", 1600) { data, len -> assembler.accept(data, len) }
    }

    BackHandler { onBack() }

    // Keep the screen on while watching; stop everything when the app goes to the background.
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) onBack() }
        lifecycle.addObserver(observer)
        onDispose {
            view.keepScreenOn = false
            lifecycle.removeObserver(observer)
            video.stop()
            audio?.stop()
            val hadAudio = audio != null
            // The composition is gone, so tell the C64U to stop from a plain thread.
            Thread {
                client.stopStream("video")
                if (hadAudio) client.stopStream("audio")
            }.start()
        }
    }

    LaunchedEffect(Unit) {
        val ip = withContext(Dispatchers.IO) { client.localAddressTowardsDevice() }
        if (ip == null) {
            status = "Couldn't find this phone's Wi-Fi address. Is it on the same network as the C64U?"
            return@LaunchedEffect
        }
        destinationIp = ip
        try {
            withContext(Dispatchers.IO) { video.start() }
        } catch (e: Exception) {
            status = "Couldn't listen on UDP port ${VideoFrameAssembler.VIDEO_PORT}: ${e.javaClass.simpleName}: ${e.message}"
            return@LaunchedEffect
        }
        when (val r = withContext(Dispatchers.IO) { client.startStream("video", "$ip:${VideoFrameAssembler.VIDEO_PORT}") }) {
            is ApiResult.Ok -> status = "Waiting for video from the C64U…"
            is ApiResult.Failed -> { status = "Couldn't start video: ${r.message}${streamHint(r.message)}"; return@LaunchedEffect }
        }
        var last = assembler.framesCompleted
        while (true) {
            delay(1000)
            val now = assembler.framesCompleted
            fps = now - last
            last = now
            status = when {
                now == 0 -> "No video yet. Sending to $ip:${VideoFrameAssembler.VIDEO_PORT}"
                fps == 0 -> "Video stalled"
                else -> "$fps fps"
            }
        }
    }

    fun toggleSound() {
        val ip = destinationIp ?: return
        if (soundOn) {
            audio?.stop()
            audio = null
            soundOn = false
            scope.launch(Dispatchers.IO) { client.stopStream("audio") }
            return
        }
        scope.launch {
            val player = try {
                withContext(Dispatchers.IO) { AudioPlayer().also { it.start() } }
            } catch (e: Exception) {
                snackbar.showSnackbar("Couldn't start sound: ${e.message}")
                return@launch
            }
            when (val r = withContext(Dispatchers.IO) { client.startStream("audio", "$ip:${VideoFrameAssembler.AUDIO_PORT}") }) {
                is ApiResult.Ok -> { audio = player; soundOn = true }
                is ApiResult.Failed -> { player.stop(); snackbar.showSnackbar("Couldn't start sound: ${r.message}${streamHint(r.message)}") }
            }
        }
    }

    fun send(cmd: MachineCommand) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { client.send(cmd) }
            if (r is ApiResult.Failed) snackbar.showSnackbar("${cmd.label} failed: ${r.message}")
        }
    }

    Scaffold(containerColor = Blue, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.fillMaxSize().background(Blue).padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("< BACK", fontFamily = Mono, color = Ink) }
                Text("LIVE SCREEN", fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink)
            }

            Box(
                Modifier.fillMaxWidth().aspectRatio(384f / 272f).background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                val f = frame
                if (f != null) {
                    Image(
                        bitmap = f,
                        contentDescription = "C64 screen",
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Text(status, fontFamily = Mono, fontSize = 12.sp, color = Ink)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SmallButton(if (soundOn) "SOUND OFF" else "SOUND ON", Modifier.weight(1f), enabled = destinationIp != null) { toggleSound() }
                SmallButton("MENU", Modifier.weight(1f)) { send(MachineCommand.MENU) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SmallButton("RESET", Modifier.weight(1f)) { send(MachineCommand.RESET) }
                SmallButton("PAUSE", Modifier.weight(1f)) { send(MachineCommand.PAUSE) }
                SmallButton("RESUME", Modifier.weight(1f)) { send(MachineCommand.RESUME) }
            }
        }
    }
}

/** The C64U only streams through its wired Ethernet port, never over Wi-Fi. */
internal fun streamHint(message: String): String {
    val m = message.lowercase()
    return if ("network interface" in m || "ethernet" in m || "link" in m) {
        ". The C64U sends video only through its Ethernet port: plug a network cable into it " +
            "(Wi-Fi alone can't stream). The phone can stay on Wi-Fi."
    } else ""
}

@Composable
private fun SmallButton(label: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(containerColor = LightBlue),
        modifier = modifier.height(56.dp),
    ) { Text(label, fontFamily = Mono, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}
