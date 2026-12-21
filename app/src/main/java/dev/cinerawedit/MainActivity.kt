package dev.cinerawedit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF080A0D)
private val Panel = Color(0xFF12161B)
private val Accent = Color(0xFFB7F36B)
private enum class Tool(val title: String) { LIGHT("LIGHT"), TONE("TONE"), COLOR("COLOR"), CROP("CROP"), DETAIL("DETAIL") }
private data class EditSnapshot(
    val exposure: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f,
    val warmth: Float = 0f, val highlights: Float = 0f, val shadows: Float = 0f,
    val tint: Float = 0f, val cropRatio: Float = 0f, val rotation: Int = 0
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { CineRawEditor() } }
}

@Composable
private fun CineRawEditor() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var selectedTool by remember { mutableStateOf(Tool.LIGHT) }
    var exposure by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(0f) }
    var warmth by remember { mutableFloatStateOf(0f) }
    var highlights by remember { mutableFloatStateOf(0f) }
    var shadows by remember { mutableFloatStateOf(0f) }
    var tint by remember { mutableFloatStateOf(0f) }
    var cropRatio by remember { mutableFloatStateOf(0f) }
    var rotation by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var loadGeneration by remember { mutableIntStateOf(0) }
    var showOriginal by remember { mutableStateOf(false) }
    var undoStack by remember { mutableStateOf(emptyList<EditSnapshot>()) }
    var redoStack by remember { mutableStateOf(emptyList<EditSnapshot>()) }
    val currentEdit = EditSnapshot(exposure, contrast, saturation, warmth, highlights, shadows, tint, cropRatio, rotation)
    fun checkpoint() {
        if (undoStack.lastOrNull() != currentEdit) undoStack = (undoStack + currentEdit).takeLast(60)
        redoStack = emptyList()
    }
    fun restoreEdit(edit: EditSnapshot) {
        exposure = edit.exposure; contrast = edit.contrast; saturation = edit.saturation
        warmth = edit.warmth; highlights = edit.highlights; shadows = edit.shadows
        tint = edit.tint; cropRatio = edit.cropRatio; rotation = edit.rotation
    }
    fun undoEdit() {
        val target = undoStack.lastOrNull() ?: return
        redoStack = (redoStack + currentEdit).takeLast(60)
        undoStack = undoStack.dropLast(1)
        restoreEdit(target)
    }
    fun redoEdit() {
        val target = redoStack.lastOrNull() ?: return
        undoStack = (undoStack + currentEdit).takeLast(60)
        redoStack = redoStack.dropLast(1)
        restoreEdit(target)
    }

    val openImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true; error = null
            source = null; preview = null
            // Persist access when supported; some providers only grant a transient read permission.
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val request = ++loadGeneration
            scope.launch {
                val rasterAttempt = withContext(Dispatchers.IO) {
                    runCatching {
                        if (Build.VERSION.SDK_INT >= 28) {
                            val src = ImageDecoder.createSource(context.contentResolver, uri)
                            ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                                val longest = maxOf(info.size.width, info.size.height)
                                if (longest > 4096) decoder.setTargetSize(info.size.width * 4096 / longest, info.size.height * 4096 / longest)
                            }
                        } else {
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                            var sample = 1
                            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
                            val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
                            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                        }
                    }
                }
                var decoded: Bitmap? = rasterAttempt.getOrNull()
                if (decoded == null) {
                    decoded = runCatching {
                        val rawBytes = withContext(Dispatchers.IO) {
                            context.contentResolver.openInputStream(uri)?.use { readBounded(it, 256 * 1024 * 1024) }
                                ?: throw IllegalStateException("Could not read the selected file")
                        }
                        withContext(Dispatchers.Default) { NativeImageEngine.decodeRaw(rawBytes, 4096) }
                    }.getOrNull()
                }
                if (request != loadGeneration) { decoded?.recycle(); return@launch }
                if (decoded == null) error = "Unsupported or invalid image. RAW/DNG support depends on decoder coverage; compressed DNG variants may be unsupported."
                source = decoded?.copy(Bitmap.Config.ARGB_8888, false)
                decoded?.recycle()
                exposure = 0f; contrast = 0f; saturation = 0f; warmth = 0f
                highlights = 0f; shadows = 0f; tint = 0f; cropRatio = 0f; rotation = 0
                undoStack = emptyList(); redoStack = emptyList()
                busy = false
            }
        }
    }
    val writeExport: (Uri?, String) -> Unit = { uri, kind ->
        val image = preview
        if (uri != null && image != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { stream ->
                        val format = when (kind) {
                            "png" -> Bitmap.CompressFormat.PNG
                            "webp" -> Bitmap.CompressFormat.WEBP
                            else -> Bitmap.CompressFormat.JPEG
                        }
                        val quality = if (kind == "png") 100 else 95
                        check(image.compress(format, quality, stream)) { "Image encoding failed" }
                    } ?: throw IllegalStateException("Could not open output file")
                } }
                if (result.isFailure) error = result.exceptionOrNull()?.message ?: "Export failed"
                busy = false
            }
        }
    }
    val saveJpeg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri -> writeExport(uri, "jpeg") }
    val savePng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri -> writeExport(uri, "png") }
    val saveWebp = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/webp")) { uri -> writeExport(uri, "webp") }

    LaunchedEffect(source, exposure, contrast, saturation, warmth, highlights, shadows, tint, cropRatio, rotation) {
        val original = source ?: run { preview = null; return@LaunchedEffect }
        busy = true
        val rendered = runCatching { withContext(Dispatchers.Default) {
            val adjusted = original.copy(Bitmap.Config.ARGB_8888, true)
            val ok = NativeImageEngine.processBitmap(adjusted, exposure, contrast, saturation, warmth, highlights, shadows, tint)
            check(ok) { "Native image processing failed" }
            val rotated = if (rotation == 0) adjusted else {
                val matrix = android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }
                Bitmap.createBitmap(adjusted, 0, 0, adjusted.width, adjusted.height, matrix, true).also { adjusted.recycle() }
            }
            if (cropRatio <= 0f) rotated else {
                val imageRatio = rotated.width.toFloat() / rotated.height
                val (width, height) = if (imageRatio > cropRatio) (rotated.height * cropRatio).toInt() to rotated.height
                                     else rotated.width to (rotated.width / cropRatio).toInt()
                val left = (rotated.width - width) / 2
                val top = (rotated.height - height) / 2
                Bitmap.createBitmap(rotated, left, top, width.coerceAtLeast(1), height.coerceAtLeast(1)).also { if (it !== rotated) rotated.recycle() }
            }
        } }.getOrElse { error = it.message ?: "Could not render this image"; null }
        preview = rendered
        busy = false
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Ink, surface = Panel)) {
        Column(Modifier.fillMaxSize().background(Ink).statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().height(62.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("CINE  /  RAW", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("CineRawEdit", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showOriginal = !showOriginal }, enabled = source != null) { Text(if (showOriginal) "EDITED" else "BEFORE", color = Accent, fontSize = 11.sp) }
                    TextButton(onClick = { saveJpeg.launch("CineRawEdit.jpg") }, enabled = preview != null && !busy) { Text("EXPORT", color = Accent, fontWeight = FontWeight.Bold) }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp).background(Panel, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                val displayed = if (showOriginal) source else preview
                if (displayed == null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("✳", color = Accent, fontSize = 38.sp)
                        Spacer(Modifier.height(10.dp))
                        Text("Your image, your vision.", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text("Open a supported photo to begin", color = Color(0xFF8B949E), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                        Spacer(Modifier.height(16.dp))
                        OutlinedButton(onClick = { openImage.launch(arrayOf("image/*", "application/octet-stream")) }) { Text("OPEN IMAGE", color = Accent) }
                    }
                } else Image(displayed.asImageBitmap(), contentDescription = "Photo preview", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                if (busy) CircularProgressIndicator(Modifier.align(Alignment.TopEnd).padding(12.dp).size(22.dp), color = Accent, strokeWidth = 2.dp)
            }
            if (error != null) Text(error!!, color = Color(0xFFFF9E80), fontSize = 12.sp, modifier = Modifier.padding(vertical = 5.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { undoEdit() }, enabled = undoStack.isNotEmpty()) { Text("UNDO", color = if (undoStack.isNotEmpty()) Accent else Color.DarkGray, fontSize = 10.sp) }
                TextButton(onClick = { redoEdit() }, enabled = redoStack.isNotEmpty()) { Text("REDO", color = if (redoStack.isNotEmpty()) Accent else Color.DarkGray, fontSize = 10.sp) }
                Tool.values().forEach { tool ->
                    TextButton(onClick = { selectedTool = tool }) {
                        Text(tool.title, color = if (selectedTool == tool) Accent else Color(0xFF78818B), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    }
                }
                TextButton(onClick = { savePng.launch("CineRawEdit.png") }, enabled = preview != null && !busy) {
                    Text("PNG", color = Color(0xFF78818B), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = { saveWebp.launch("CineRawEdit.webp") }, enabled = preview != null && !busy) {
                    Text("WEBP", color = Color(0xFF78818B), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            when (selectedTool) {
                Tool.LIGHT -> {
                    EditSlider("EXPOSURE", exposure, -5f..5f, "%.2f EV".format(exposure), { checkpoint(); exposure = it }, source != null)
                    EditSlider("CONTRAST", contrast, -1f..1f, "%+.0f".format(contrast * 100), { checkpoint(); contrast = it }, source != null)
                }
                Tool.TONE -> {
                    EditSlider("HIGHLIGHTS", highlights, -1f..1f, "%+.0f".format(highlights * 100), { checkpoint(); highlights = it }, source != null)
                    EditSlider("SHADOWS", shadows, -1f..1f, "%+.0f".format(shadows * 100), { checkpoint(); shadows = it }, source != null)
                }
                Tool.COLOR -> {
                    EditSlider("SATURATION", saturation, -1f..1f, "%+.0f".format(saturation * 100), { checkpoint(); saturation = it }, source != null)
                    EditSlider("TEMPERATURE", warmth, -1f..1f, "%+.0f".format(warmth * 100), { checkpoint(); warmth = it }, source != null)
                    EditSlider("TINT", tint, -1f..1f, "%+.0f".format(tint * 100), { checkpoint(); tint = it }, source != null)
                }
                Tool.CROP -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("CROP / ROTATE", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        TextButton(onClick = { checkpoint(); rotation = (rotation + 90) % 360 }, enabled = source != null) { Text("ROTATE 90°", color = Accent, fontSize = 10.sp) }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("FREE" to 0f, "1:1" to 1f, "4:5" to 0.8f, "3:2" to 1.5f, "16:9" to (16f/9f)).forEach { (label, ratio) ->
                            FilterChip(selected = cropRatio == ratio, onClick = { if (cropRatio != ratio) { checkpoint(); cropRatio = ratio } }, label = { Text(label) }, enabled = source != null)
                        }
                    }
                }
                Tool.DETAIL -> Text("Detail tools are planned for a later processing milestone.", color = Color(0xFF8B949E), fontSize = 12.sp, modifier = Modifier.padding(vertical = 18.dp))
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Raster edit preview · up to 4096 px", color = Color(0xFF68717A), fontSize = 10.sp)
                TextButton(onClick = { checkpoint(); restoreEdit(EditSnapshot()) }, enabled = source != null) { Text("RESET", color = Accent, fontSize = 10.sp) }
            }
        }
    }
}

private fun readBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream(64 * 1024)
    val buffer = ByteArray(64 * 1024)
    var total = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        require(total <= maxBytes) { "Image exceeds the 256 MiB import limit" }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

@Composable
private fun EditSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, valueText: String, onChange: (Float) -> Unit, enabled: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
        Text(valueText, color = Color.White, fontSize = 11.sp)
    }
    Slider(value = value, onValueChange = onChange, valueRange = range, enabled = enabled, colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent), modifier = Modifier.height(34.dp))
}

object NativeImageEngine {
    init { System.loadLibrary("cinerawedit") }
    external fun decodeRaw(encoded: ByteArray, maxEdge: Int): Bitmap?
    external fun processBitmap(bitmap: Bitmap, exposure: Float, contrast: Float, saturation: Float, warmth: Float, highlights: Float, shadows: Float, tint: Float): Boolean
    external fun applyExposure(value: Float, ev: Float): Float
    external fun version(): Int
}
