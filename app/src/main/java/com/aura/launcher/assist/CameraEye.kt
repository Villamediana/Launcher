package com.aura.launcher.assist

import android.content.Context
import android.graphics.Bitmap
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The assistant's own eyes: a photo from the back or the front camera,
 * taken without opening the camera app (the card stays where it is).
 */
object CameraEye {

    suspend fun shoot(context: Context, owner: LifecycleOwner, front: Boolean): Bitmap {
        val provider = suspendCancellableCoroutine { cont ->
            val f = ProcessCameraProvider.getInstance(context)
            f.addListener({ runCatching { f.get() }.onSuccess { cont.resume(it) }.onFailure { cont.resumeWithException(it) } }, ContextCompat.getMainExecutor(context))
        }
        val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        if (!provider.hasCamera(selector)) throw IllegalStateException(if (front) "no front camera" else "no back camera")
        val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
        provider.bindToLifecycle(owner, selector, capture)
        try {
            // A moment for exposure and focus to settle; the first frame is often dark.
            delay(600)
            return take(context, capture)
        } finally {
            provider.unbind(capture)
        }
    }

    suspend fun take(context: Context, capture: ImageCapture): Bitmap = suspendCancellableCoroutine { cont ->
        capture.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val b = runCatching { upright(image) }
                image.close()
                b.onSuccess { cont.resume(it) }.onFailure { cont.resumeWithException(it) }
            }
            override fun onError(exception: ImageCaptureException) = cont.resumeWithException(exception)
        })
    }

    fun upright(image: ImageProxy): Bitmap = Attachments.rotate(image.toBitmap(), image.imageInfo.rotationDegrees)
}

/** The camera inside the card: point, shoot, and the photo goes with the next question. */
@Composable
fun CameraSheet(onShot: (Bitmap) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    // Back closes the camera, not the whole assistant.
    androidx.activity.compose.BackHandler(onBack = onClose)
    var front by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    val controller = remember {
        LifecycleCameraController(context).apply { setEnabledUseCases(LifecycleCameraController.IMAGE_CAPTURE) }
    }
    androidx.compose.runtime.LaunchedEffect(controller) {
        controller.initializationFuture.addListener({ ready = true }, ContextCompat.getMainExecutor(context))
    }
    DisposableEffect(owner) {
        controller.bindToLifecycle(owner)
        onDispose { controller.unbind() }
    }
    controller.cameraSelector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { PreviewView(it).apply { this.controller = controller; scaleType = PreviewView.ScaleType.FILL_CENTER } },
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier.statusBarsPadding().padding(16.dp).size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.4f)).clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, null, tint = Color.White) }
        Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 28.dp),
        ) {
            Box(Modifier.size(52.dp))
            Box(
                Modifier.size(76.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).padding(8.dp).clip(CircleShape)
                    .background(if (busy) Color.White.copy(alpha = 0.5f) else Color.White)
                    .clickable(enabled = ready && !busy) {
                        busy = true
                        runCatching { controller.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val b = runCatching { CameraEye.upright(image) }.getOrNull()
                                image.close()
                                busy = false
                                if (b != null) onShot(b)
                            }
                            override fun onError(exception: ImageCaptureException) { busy = false }
                        }) }.onFailure { busy = false }
                    },
            )
            Box(
                Modifier.size(52.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.4f)).clickable { front = !front },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Cameraswitch, null, tint = Color.White) }
        }
    }
}
