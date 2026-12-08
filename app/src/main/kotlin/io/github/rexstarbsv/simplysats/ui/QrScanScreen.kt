// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.ReaderException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import io.github.rexstarbsv.simplysats.R
import java.util.concurrent.Executors

/** Reads one QR code with the camera and hands its text over. Nothing is kept or logged here. */
@Composable
fun QrScanScreen(onResult: (String) -> Unit, onCancel: () -> Unit, title: Int = R.string.scan_title) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    ScreenScaffold(stringResource(title), onCancel, scroll = false) {
        if (!granted) {
            ScanPermissionBody(onAllow = { ask.launch(Manifest.permission.CAMERA) }, onCancel = onCancel)
        } else {
            CameraPreview(onResult)
            QuietButton(stringResource(R.string.cancel), onCancel)
        }
    }
}

/**
 * The camera for a code made of several frames (the offline signer's animated QR): it keeps reading and hands over every
 * text it decodes, one after another, without repeating the one it just gave. Collecting the frames, and what to do with
 * them, belongs to [onText]'s caller. The permission is asked on use; nothing is kept or logged here.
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
        CameraPreview(onText, continuous = true)
    }
}

@Composable
fun ScanPermissionBody(onAllow: () -> Unit, onCancel: () -> Unit) {
    Body(stringResource(R.string.scan_permission))
    AppButton(stringResource(R.string.scan_allow), onAllow, Modifier.fillMaxWidth())
    QuietButton(stringResource(R.string.cancel), onCancel)
}

/** What the camera bound for one scanner, so leaving the screen can let it go. */
private class CameraHold {
    @Volatile var closed = false
    var provider: ProcessCameraProvider? = null
    var preview: Preview? = null
    var analysis: ImageAnalysis? = null
}

@Composable
private fun CameraPreview(onResult: (String) -> Unit, continuous: Boolean = false) {
    val owner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val reader = remember {
        MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)) }
    }
    val hold = remember { CameraHold() }
    DisposableEffect(Unit) {
        onDispose {
            hold.closed = true
            hold.analysis?.clearAnalyzer()
            val use = listOfNotNull(hold.preview, hold.analysis)
            if (use.isNotEmpty()) hold.provider?.unbind(*use.toTypedArray())
            executor.shutdown()
        }
    }
    var done by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf<String?>(null) }
    var lastAt by remember { mutableStateOf(0L) }
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(360.dp),
        factory = { ctx ->
            // COMPATIBLE draws the camera inside the Compose layout; a SurfaceView sits behind the window and shows black
            val view = PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                if (hold.closed) return@addListener
                val provider = future.get()
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(
                        androidx.camera.core.resolutionselector.ResolutionSelector.Builder().setResolutionStrategy(
                            androidx.camera.core.resolutionselector.ResolutionStrategy(
                                android.util.Size(1280, 720),
                                androidx.camera.core.resolutionselector.ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        ).build(),
                    ).build()
                analysis.setAnalyzer(executor) { image ->
                    val text = if (done || hold.closed) null else decode(reader, image)
                    image.close()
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
                hold.provider = provider
                hold.preview = preview
                hold.analysis = analysis
                provider.unbindAll()
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }, ContextCompat.getMainExecutor(ctx))
            view
        },
    )
}

private fun decode(reader: MultiFormatReader, image: ImageProxy): String? {
    val plane = image.planes[0]
    val buffer = plane.buffer
    val data = ByteArray(buffer.remaining())
    buffer.get(data)
    val w = image.width
    val h = image.height
    // A code photographed off another screen: try the whole picture, then the middle half (larger modules), each with
    // the local binarizer and then the global one, which copes better with screen glare and moire.
    val side = minOf(w, h) / 2
    val crops = listOf(intArrayOf(0, 0, w, h), intArrayOf((w - side) / 2, (h - side) / 2, side, side))
    try {
        for (c in crops) {
            val source = PlanarYUVLuminanceSource(data, plane.rowStride, h, c[0], c[1], c[2], c[3], false)
            for (bitmap in listOf(BinaryBitmap(HybridBinarizer(source)), BinaryBitmap(GlobalHistogramBinarizer(source)))) {
                try {
                    return reader.decodeWithState(bitmap).text
                } catch (e: ReaderException) {
                } finally {
                    reader.reset()
                }
            }
        }
        return null
    } finally {
        data.fill(0)
    }
}
