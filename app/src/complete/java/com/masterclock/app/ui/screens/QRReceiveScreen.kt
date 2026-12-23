package com.masterclock.app.ui.screens

import android.Manifest
import android.util.Log
import android.view.ViewGroup
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.masterclock.app.R
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun QRReceiveScreen(
    onResult: (String) -> Unit,
    onBack: () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    // Set where the camera will not bind: a device with a front camera alone, one held by another
    // app. The failure went to the log, and the screen stayed blank under "Align the code".
    var cameraFailed by remember { mutableStateOf(false) }
    val cameraPermissionState = rememberPermissionState(Manifest.permission.CAMERA)

    LaunchedEffect(Unit) {
        cameraPermissionState.launchPermissionRequest()
    }

    ToolScaffold(
        title = stringResource(R.string.qr_scan_title),
        onBack = onBack
    ) { pad ->
        if (cameraPermissionState.status.isGranted) {
            // Guards against onResult() firing more than once: setAnalyzer() keeps delivering
            // frames (and can decode successfully on several in a row) until the camera is actually
            // unbound in response to the first onResult(), which doesn't happen instantly. It lives
            // out here rather than in the factory so that leaving the screen can set it too.
            val hasScanned = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
            // The camera is bound to the Activity's lifecycle, not this screen's: the navigation
            // stack installs a saveable-state decorator and no lifecycle decorator, so
            // LocalLifecycleOwner here is the Activity. Nothing therefore ended the session on the
            // way out -- backing out without scanning left the camera open and analysing for the
            // life of the Activity, with the indicator lit and one executor leaked per visit, and a
            // code entering frame afterwards still called onResult from whatever screen the user
            // had reached by then.
            val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
            val cameraProvider = remember { java.util.concurrent.atomic.AtomicReference<ProcessCameraProvider?>(null) }
            // The analyzer is built once by the factory below, so it would otherwise hold the first
            // composition's callback for as long as it runs.
            val currentOnResult by rememberUpdatedState(onResult)

            DisposableEffect(Unit) {
                onDispose {
                    hasScanned.set(true)
                    runCatching { cameraProvider.getAndSet(null)?.unbindAll() }
                    analysisExecutor.shutdown()
                }
            }

            Box(Modifier.fillMaxSize().padding(pad)) {
                AndroidView(
                    factory = { ctx ->
                        val previewView = PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                        
                        val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                        cameraProviderFuture.addListener({
                            // CameraX that could not start -- a camera switched off by the device's
                            // policy, a camera service that is down -- hands its failure over here,
                            // thrown by get(). Outside any try it closed the app, where the screen
                            // has a sentence for exactly this.
                            val provider = try {
                                cameraProviderFuture.get()
                            } catch (e: Exception) {
                                Log.e("QRReceiveScreen", "Camera could not be initialised", e)
                                cameraFailed = true
                                return@addListener
                            }
                            // The provider arrives asynchronously, so the screen can have been left
                            // -- or a code already read -- by the time it does. Binding then would
                            // open a camera that nothing is left to close.
                            if (hasScanned.get()) {
                                return@addListener
                            }
                            cameraProvider.set(provider)
                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }

                            val imageAnalysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()

                            // One reader and one buffer for every frame, on the analyser's single
                            // thread. Each frame built a reader for every kind of barcode and a new
                            // array the size of the image, thirty times a second while the camera
                            // looked for a code; this app's are QR codes.
                            // Codes from this app now carry an ECI marker for UTF-8; the character
                            // set is for codes that state none. Older ones from this app hold only
                            // what survived ISO-8859-1 -- anything else was already '?' -- and
                            // JSON's ASCII reads the same either way.
                            val reader = MultiFormatReader().apply {
                                setHints(mapOf(
                                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                                    DecodeHintType.CHARACTER_SET to Charsets.UTF_8.name(),
                                ))
                            }
                            var data = ByteArray(0)
                            imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                val plane = imageProxy.planes[0]
                                val buffer = plane.buffer
                                if (data.size != buffer.remaining()) data = ByteArray(buffer.remaining())
                                buffer.get(data)

                                // A row of the Y plane is rowStride bytes long, which is the image
                                // width plus whatever padding the camera adds -- many devices pad
                                // to an alignment. Reading rows as width bytes long sheared every
                                // frame on those, and no code was ever found. The padded width is
                                // the data's width; the crop is the image's.
                                val source = PlanarYUVLuminanceSource(
                                    data, plane.rowStride, imageProxy.height,
                                    0, 0, imageProxy.width, imageProxy.height, false
                                )
                                val binaryBitmap = BinaryBitmap(HybridBinarizer(source))
                                
                                try {
                                    val result = reader.decodeWithState(binaryBitmap)
                                    if (hasScanned.compareAndSet(false, true)) {
                                        currentOnResult(result.text)
                                    }
                                } catch (_: Exception) {
                                    // No code found
                                } finally {
                                    reader.reset()
                                    imageProxy.close()
                                }
                            }

                            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                            try {
                                provider.unbindAll()
                                provider.bindToLifecycle(
                                    lifecycleOwner, cameraSelector, preview, imageAnalysis
                                )
                            } catch (e: Exception) {
                                Log.e("QRReceiveScreen", "Failed to bind camera preview", e)
                                cameraFailed = true
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        
                        previewView
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Overlay instructions
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)
                ) {
                    Text(
                        stringResource(if (cameraFailed) R.string.qr_no_camera else R.string.qr_align),
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            // A way to grant it. Refused with "don't ask again", Android shows no prompt any more and
            // the screen was a sentence with nothing to do about it; the app's settings page is
            // where the permission can still be given.
            val context = androidx.compose.ui.platform.LocalContext.current
            Column(Modifier.fillMaxSize().padding(pad).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.qr_camera_permission), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Button(onClick = {
                    context.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(android.net.Uri.fromParts("package", context.packageName, null))
                    )
                }) { Text(stringResource(R.string.qr_open_settings)) }
            }
        }
    }
}
