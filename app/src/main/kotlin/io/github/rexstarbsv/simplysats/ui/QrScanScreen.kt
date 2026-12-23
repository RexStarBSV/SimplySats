// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.Column
import io.github.rexstarbsv.simplysats.ui.theme.LocalSatsColors
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.zxing.MultiFormatReader
import io.github.rexstarbsv.simplysats.core.print.AdaptiveQrSize
import io.github.rexstarbsv.simplysats.core.print.QrReading
import io.github.rexstarbsv.simplysats.core.print.QrScanProfile
import com.google.zxing.PlanarYUVLuminanceSource
import io.github.rexstarbsv.simplysats.R
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reads one QR code with the camera and hands its text over. Nothing is kept or logged here. [largestCodeBytes] is the
 * largest code, as text in bytes, the caller can receive; null means it is unbounded (see [QrScanProfile.analysisSize]).
 * [adaptive] is for a screen that takes both signer frames and raw codes: it starts at 640x480 and goes to 1920x1080 once, see [AdaptiveQrSize].
 */
@Composable
fun QrScanScreen(onResult: (String) -> Unit, onCancel: () -> Unit, title: Int = R.string.scan_title, largestCodeBytes: Int? = null, adaptive: Boolean = false) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    ScreenScaffold(stringResource(title), onCancel, scroll = false, cameraBar = true) {
        if (!granted) {
            ScanPermissionBody(onAllow = { ask.launch(Manifest.permission.CAMERA) }, onCancel = onCancel)
        } else {
            CameraPreview(onResult, largestCodeBytes = largestCodeBytes, adaptive = adaptive, onCancel = onCancel)
        }
    }
}

/**
 * The camera for a code made of several frames (the offline signer's animated QR): it keeps reading and hands over every
 * text it decodes, one after another, without repeating the one it just gave. Collecting the frames, and what to do with
 * them, belongs to [onText]'s caller. It also takes a raw single code of any size, so it starts at 640x480 and, if nothing
 * decodes within 3 s, reads at 1920x1080 for the rest of the scan (see [AdaptiveQrSize]). The permission is asked on use; nothing is kept or logged here.
 */
@Composable
fun QrFrameScanner(onText: (String) -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    if (!granted) {
        Body(stringResource(R.string.scan_permission))
        AppButton(stringResource(R.string.scan_allow), { ask.launch(Manifest.permission.CAMERA) }, Modifier.fillMaxWidth())
    } else {
        CameraPreview(onText, continuous = true, adaptive = true)
    }
}

@Composable
fun ScanPermissionBody(onAllow: () -> Unit, onCancel: () -> Unit) {
    Body(stringResource(R.string.scan_permission))
    AppButton(stringResource(R.string.scan_allow), onAllow, Modifier.fillMaxWidth())
    QuietButton(stringResource(R.string.cancel), onCancel)
}

/**
 * A steady 30 fps auto-exposure target, asked for only on a back camera that lists exactly (30, 30): measured as the one
 * camera change that raised and steadied the read rate. Everything else (auto exposure, focus) stays as it was.
 */
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
private object SteadyFps {
    private val RANGE = android.util.Range(30, 30)

    /** Reads the range list of the very camera [CameraSelector.DEFAULT_BACK_CAMERA] binds; anything uncertain means no request. */
    fun supported(provider: ProcessCameraProvider): Boolean = try {
        val info = CameraSelector.DEFAULT_BACK_CAMERA.filter(provider.availableCameraInfos).firstOrNull()
        val ranges = info?.let {
            Camera2CameraInfo.from(it).getCameraCharacteristic(
                android.hardware.camera2.CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES,
            )
        }
        ranges != null && QrScanProfile.steadyFpsListed(ranges.map { it.lower to it.upper })
    } catch (e: Exception) {
        false
    }

    fun <T> request(extender: Camera2Interop.Extender<T>) {
        extender.setCaptureRequestOption(android.hardware.camera2.CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, RANGE)
    }
}

/** What the camera bound for one scanner, so leaving the screen can let it go. */
private class CameraHold {
    @Volatile var closed = false
    var provider: ProcessCameraProvider? = null
    var preview: Preview? = null
    var analysis: ImageAnalysis? = null
    var camera: Camera? = null
    var rebindLarge: () -> Unit = {}
}

@Composable
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
private fun CameraPreview(
    onResult: (String) -> Unit,
    continuous: Boolean = false,
    largestCodeBytes: Int? = null,
    adaptive: Boolean = false,
    /** Cancel sits on the row under the picture, with the light button at the far right. */
    onCancel: (() -> Unit)? = null,
) {
    val owner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val reader = remember {
        QrReading.newReader()
    }
    val rotation = remember { RotationBuffer() }
    val hold = remember { CameraHold() }
    val adaptiveSize = remember { AdaptiveQrSize() }
    val escalating = remember { AtomicBoolean(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    DisposableEffect(owner) {
        val watch = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                torchOn = TorchState.afterLeaving(torchOn)
                hold.camera?.cameraControl?.enableTorch(false)
            }
        }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
    DisposableEffect(Unit) {
        onDispose {
            hold.closed = true
            hold.camera?.cameraControl?.enableTorch(false)
            hold.camera = null
            hold.analysis?.clearAnalyzer()
            val use = listOfNotNull(hold.preview, hold.analysis)
            if (use.isNotEmpty()) hold.provider?.unbind(*use.toTypedArray())
            executor.shutdown()
        }
    }
    var done by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf<String?>(null) }
    var lastAt by remember { mutableStateOf(0L) }
    Column {
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(360.dp),
        factory = { ctx ->
            // COMPATIBLE draws the camera inside the Compose layout; a SurfaceView sits behind the window and shows black
            val view = PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                if (hold.closed) return@addListener
                val provider = future.get()
                val steady = SteadyFps.supported(provider)
                val previewBuilder = Preview.Builder()
                if (steady) SteadyFps.request(Camera2Interop.Extender(previewBuilder))
                val preview = previewBuilder.build().also { it.setSurfaceProvider(view.surfaceProvider) }
                fun buildAnalysis(size: QrScanProfile.Size): ImageAnalysis {
                    val builder = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setResolutionSelector(
                            ResolutionSelector.Builder()
                                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                                .setResolutionStrategy(
                                    ResolutionStrategy(
                                        android.util.Size(size.width, size.height),
                                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                                    ),
                                ).build(),
                        )
                    if (steady) SteadyFps.request(Camera2Interop.Extender(builder))
                    val built = builder.build()
                    built.setAnalyzer(executor) { image ->
                        if (adaptive && adaptiveSize.onFrame(android.os.SystemClock.elapsedRealtime()) !== AdaptiveQrSize.START &&
                            escalating.compareAndSet(false, true)) {
                            ContextCompat.getMainExecutor(ctx).execute { hold.rebindLarge() }
                        }
                        val text = if (done || hold.closed) null else decode(reader, image, rotation)
                        image.close()
                        if (text != null) adaptiveSize.onDecode()
                        val now = System.currentTimeMillis()
                        if (text != null && continuous && (text != last || now - lastAt > 1_500)) {
                            last = text
                            lastAt = now
                            ContextCompat.getMainExecutor(ctx).execute { if (!hold.closed) onResult(text) }
                        } else if (text != null && !continuous && !done) {
                            done = true
                            ContextCompat.getMainExecutor(ctx).execute { if (!hold.closed) onResult(text) }
                        }
                    }
                    return built
                }
                val startSize = if (adaptive) AdaptiveQrSize.START else QrScanProfile.analysisSize(largestCodeBytes)
                fun bindAnalysis(size: QrScanProfile.Size) {
                    val analysis = buildAnalysis(size)
                    hold.analysis = analysis
                    val bound = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
                    hold.camera = bound
                    if (torchOn) bound.cameraControl.enableTorch(true)
                }
                // Runs on the main thread, once: the old analysis is let go and a new one at the large size is bound beside the
                // kept preview. If that fails, a fresh analysis at the start size is bound, so the scan never goes dead.
                hold.rebindLarge = {
                    if (!hold.closed) {
                        runCatching {
                            val old = hold.analysis
                            if (old != null) { old.clearAnalyzer(); provider.unbind(old) }
                            bindAnalysis(AdaptiveQrSize.ESCALATED)
                        }.onFailure {
                            if (!hold.closed) runCatching { bindAnalysis(startSize) }
                        }
                    }
                }
                val analysis = buildAnalysis(startSize)
                hold.provider = provider
                hold.preview = preview
                hold.analysis = analysis
                provider.unbindAll()
                val camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                hold.camera = camera
                hasFlash = TorchState.visible(camera.cameraInfo.hasFlashUnit())
            }, ContextCompat.getMainExecutor(ctx))
            view
        },
    )
    BatterySaverHint()
    if (hasFlash || onCancel != null) {
        // Cancel at the left, the light at the far right, both on one row under the picture, both as pills
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            if (onCancel != null) QuietButton(stringResource(R.string.cancel), onCancel) else Spacer(Modifier.width(1.dp))
            if (hasFlash) {
                // white on a dark scrim in both themes, with a pill round it
                androidx.compose.material3.Button(
                    onClick = {
                        torchOn = TorchState.toggled(torchOn)
                        hold.camera?.cameraControl?.enableTorch(torchOn)
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = androidx.compose.ui.graphics.Color(0xCC000000),
                        contentColor = androidx.compose.ui.graphics.Color.White,
                    ),
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, LocalSatsColors.current.brand),
                ) {
                    androidx.compose.material3.Icon(TorchIcon, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    androidx.compose.material3.Text(stringResource(if (TorchState.offersTurnOff(torchOn)) R.string.scan_light_off else R.string.scan_light_on))
                }
            }
        }
    }
    }
}

private class RotationBuffer {
    var bytes = ByteArray(0)
}

private fun decode(reader: MultiFormatReader, image: ImageProxy, rotation: RotationBuffer): String? {
    val plane = image.planes[0]
    val buffer = plane.buffer
    val data = ByteArray(buffer.remaining())
    buffer.get(data)
    val w = image.width
    val h = image.height
    // A code photographed off another screen: the whole picture, then the middle half, each with the local and the global
    // binarizer; only when all miss, the same on the picture turned 90 degrees (QrReading).
    if (rotation.bytes.size < w * h) rotation.bytes = ByteArray(w * h)
    try {
        return QrReading.readWithRetry(reader, PlanarYUVLuminanceSource(data, plane.rowStride, h, 0, 0, w, h, false), rotation.bytes)
    } finally {
        data.fill(0)
        rotation.bytes.fill(0)
    }
}

/** A small torch drawn as a path (the Material "flashlight" shape): the app carries no icon library beyond the core set. */
private val TorchIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "Torch", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).addPath(
        pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString("M6,2v6h0.01L6,8.01 10,12v10h4V12l4,-3.99V8h0.01L18,8V2H6z").toNodes(),
        fill = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.White),
    ).build()
}
