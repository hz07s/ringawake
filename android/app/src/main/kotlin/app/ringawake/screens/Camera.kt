package app.ringawake.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.ringawake.logic.Look
import app.ringawake.ui.Btn
import app.ringawake.ui.Loading
import app.ringawake.ui.Note
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation

/** Reads a QR without any service: the image is decoded here and thrown away. The permission is asked for only on getting here. */
@Composable
fun Camera(modifier: Modifier, onRead: (String) -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; asked = true }
    if (allowed) Finder(modifier, onRead) else Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Note(if (asked) "Sin permiso para la cámara no se puede leer el QR. Puedes escribir el código, o darlo en los ajustes de la app." else "La cámara solo se usa en esta pantalla.", if (asked) Look.WARN else Look.PLAIN, loud = asked)
        Btn("Permitir la cámara", { ask.launch(Manifest.permission.CAMERA) }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun Finder(modifier: Modifier, onRead: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val read by rememberUpdatedState(onRead)
    var request by remember { mutableStateOf<SurfaceRequest?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(owner) {
        val worker = Executors.newSingleThreadExecutor { Thread(it, "qr") }
        val preview = Preview.Builder().build().apply { setSurfaceProvider { request = it } }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        val main = context.mainExecutor
        // Kept until another one comes in front: one code is read once.
        var last: String? = null
        analysis.setAnalyzer(worker) { image ->
            val text = image.use(::readQr)
            if (text != null && text != last) {
                last = text
                main.execute { read(text) }
            }
        }
        try {
            val provider = ProcessCameraProvider.awaitInstance(context)
            try {
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                awaitCancellation()
            } finally {
                provider.unbind(preview, analysis)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Without a back camera, or taken by another app.
            failed = true
        } finally {
            analysis.clearAnalyzer()
            worker.shutdown()
        }
    }
    val surface = request
    when {
        failed -> Note("No se pudo abrir la cámara. Escribe el código.", Look.WARN, modifier, loud = true)
        surface == null -> Loading("Abriendo la cámara", modifier)
        else -> CameraXViewfinder(surface, modifier.aspectRatio(1f).semantics { contentDescription = "Vista de la cámara" })
    }
}

/** Only the brightness, which is the first plane. */
private fun readQr(image: ImageProxy): String? {
    val plane = image.planes[0]
    val bytes = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
    return decodeQr(bytes, plane.rowStride, image.width, image.height)
}

internal fun decodeQr(bytes: ByteArray, stride: Int, width: Int, height: Int): String? {
    // The last row may come without its padding.
    if (bytes.size < stride * (height - 1) + width) return null
    val full = if (bytes.size >= stride * height) bytes else bytes.copyOf(stride * height)
    val source = PlanarYUVLuminanceSource(full, stride, height, 0, 0, width, height, false)
    return try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))).text
    } catch (_: ReaderException) {
        null
    }
}
