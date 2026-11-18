package vn.cfop.rubik.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors
import vn.cfop.rubik.solver.ColorAssigner
import vn.cfop.rubik.solver.GridSampler

/** Thứ tự quét: F, R, B, L, U, D (chỉ xoay khối ít nhất). Số = chỉ số mặt trong U R F D L B. */
private val SCAN_ORDER = listOf(2, 1, 5, 4, 0, 3)

private val SCAN_FACE_TITLES = listOf(
    "Mặt xanh lá (trước)",
    "Mặt cam (phải)",
    "Mặt xanh dương (sau)",
    "Mặt đỏ (trái)",
    "Mặt vàng (trên)",
    "Mặt trắng (dưới)",
)

private val SCAN_INSTRUCTIONS = listOf(
    "Cầm khối: mặt vàng lên trên, mặt xanh lá hướng vào camera.",
    "Xoay cả khối sang trái 90° (vàng vẫn ở trên) để mặt cam hướng vào camera.",
    "Xoay tiếp sang trái 90° nữa để mặt xanh dương hướng vào camera.",
    "Xoay tiếp sang trái 90° nữa để mặt đỏ hướng vào camera.",
    "Xoay thêm 1 lần để về mặt xanh lá hướng camera, rồi nghiêng đầu trên của khối về phía camera " +
        "để mặt vàng hướng vào camera.",
    "Về lại: xanh lá hướng camera, vàng ở trên. Rồi ngả đầu trên của khối ra sau " +
        "để mặt trắng hướng vào camera.",
)

/** Màu tâm của mỗi mặt U R F D L B (khớp InputScreen). */
private val CENTER_COLOR_OF_FACE = listOf(3, 4, 2, 0, 1, 5)
private val SCAN_COLOR_NAMES = listOf("trắng", "đỏ", "xanh lá", "vàng", "cam", "xanh dương")

private fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Lấy mẫu 9 ô từ mỗi khung hình, lọc trung vị 5 khung gần nhất cho ổn định. */
private class CellAnalyzer(private val onReading: (IntArray) -> Unit) : ImageAnalysis.Analyzer {
    private val history = ArrayDeque<IntArray>()
    private var lastPost = 0L
    private val main = Handler(Looper.getMainLooper())

    override fun analyze(image: ImageProxy) {
        try {
            val plane = image.planes[0]
            val reading = GridSampler.sample(
                plane.buffer, image.width, image.height,
                plane.rowStride, plane.pixelStride,
                image.imageInfo.rotationDegrees,
            )
            history.addLast(reading)
            while (history.size > 5) history.removeFirst()
            val now = System.currentTimeMillis()
            if (now - lastPost >= 100) {
                lastPost = now
                val med = IntArray(27) { k ->
                    val v = history.map { it[k] }.sorted()
                    v[v.size / 2]
                }
                main.post { onReading(med) }
            }
        } finally {
            image.close()
        }
    }
}

/**
 * Quét khối bằng camera: lần lượt 6 mặt, mỗi mặt chụp 1 lần. Xong thì trả về
 * 54 mã màu (U R F D L B) qua [onDone] để màn nhập hiển thị và cho sửa tiếp.
 */
@Composable
fun CameraScanScreen(
    onDone: (IntArray) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) launcher.launch(Manifest.permission.CAMERA)
    }

    // Khoá dọc trong lúc quét để lưới 3x3 khớp với khung hình.
    DisposableEffect(Unit) {
        val act = context.findActivity()
        val old = act?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose { act?.requestedOrientation = old }
    }

    var step by remember { mutableIntStateOf(0) }
    // Màu thô đã chụp của từng mặt (theo chỉ số mặt U R F D L B), 27 số mỗi mặt.
    val captured = remember { mutableStateListOf<IntArray?>(null, null, null, null, null, null) }
    var live by remember { mutableStateOf(IntArray(27) { 128 }) }

    val face = SCAN_ORDER[step.coerceAtMost(5)]
    val expectedCenter = CENTER_COLOR_OF_FACE[face]
    val liveClass = IntArray(9) { k ->
        ColorAssigner.nearestCanonical(live[k * 3], live[k * 3 + 1], live[k * 3 + 2])
    }
    val centerMismatch = liveClass[4] != expectedCenter

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onCancel) { Text("← Nhập tay") }
        }
        Text("Quét khối bằng camera", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "Mặt ${step + 1}/6 — ${SCAN_FACE_TITLES[step]}",
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(SCAN_INSTRUCTIONS[step], fontSize = 13.sp, color = Color.Gray)
        Spacer(Modifier.height(8.dp))

        if (!hasPermission) {
            Text(
                "App cần quyền dùng camera để quét khối. Anh cấp quyền rồi thử lại, " +
                    "hoặc quay về nhập tay.",
                color = Color.Red,
                fontSize = 14.sp,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) {
                Text("Cấp quyền camera")
            }
        } else {
            CameraBox(onReading = { live = it }, liveClass = liveClass)
            Spacer(Modifier.height(6.dp))
            if (centerMismatch) {
                Text(
                    "Ô giữa trông giống màu ${SCAN_COLOR_NAMES[liveClass[4]]}, " +
                        "cần ${SCAN_COLOR_NAMES[expectedCenter]}. Kiểm tra lại mặt và hướng cầm khối, " +
                        "hoặc thêm ánh sáng.",
                    color = Color(0xFFD32F2F),
                    fontSize = 13.sp,
                )
            } else {
                Text(
                    "Đặt mặt khối vừa khung, 9 chấm màu khớp 9 ô thì bấm Chụp.",
                    color = Color.Gray,
                    fontSize = 13.sp,
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        // Các mặt đã chụp (màu thô từ camera) để anh soát trước khi giải.
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (s in 0 until 6) {
                val f = SCAN_ORDER[s]
                val data = captured[f]
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .border(
                            if (s == step) 2.dp else 1.dp,
                            if (s == step) Color.Black else Color(0xFF9E9E9E),
                            RoundedCornerShape(4.dp),
                        ),
                ) {
                    if (data != null) {
                        Column {
                            for (r in 0 until 3) {
                                Row {
                                    for (c in 0 until 3) {
                                        val k = (r * 3 + c) * 3
                                        Box(
                                            Modifier
                                                .size(14.dp)
                                                .background(Color(data[k], data[k + 1], data[k + 2]))
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { if (step > 0) step-- },
                enabled = step > 0,
            ) { Text("← Chụp lại mặt trước") }
            Button(
                onClick = {
                    captured[face] = live.copyOf()
                    if (step < 5) {
                        step++
                    } else {
                        val rgb = IntArray(162)
                        for (f in 0 until 6) {
                            val d = captured[f] ?: IntArray(27) { 128 }
                            System.arraycopy(d, 0, rgb, f * 27, 27)
                        }
                        onDone(ColorAssigner.assign(rgb))
                    }
                },
                enabled = hasPermission,
                modifier = Modifier.weight(1f),
            ) {
                Text(if (step < 5) "Chụp mặt này →" else "Chụp & xong ✓", fontSize = 15.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Mẹo: quét chỗ sáng đều, tránh bóng đổ và đèn vàng. Quét xong anh vẫn sửa được từng ô ở màn sau.",
            fontSize = 12.sp,
            color = Color.Gray,
        )
    }
}

@Composable
private fun CameraBox(onReading: (IntArray) -> Unit, liveClass: IntArray) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val providerHolder = remember { arrayOfNulls<ProcessCameraProvider>(1) }
    val analyzer = remember { CellAnalyzer(onReading) }

    DisposableEffect(Unit) {
        onDispose {
            providerHolder[0]?.unbindAll()
            executor.shutdown()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                }
                val future = ProcessCameraProvider.getInstance(ctx)
                future.addListener({
                    val provider = future.get()
                    providerHolder[0] = provider
                    val selector = ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .build()
                    val preview = Preview.Builder()
                        .setResolutionSelector(selector)
                        .build()
                        .also { it.setSurfaceProvider(previewView.surfaceProvider) }
                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(selector)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { it.setAnalyzer(executor, analyzer) }
                    try {
                        provider.unbindAll()
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis,
                        )
                    } catch (e: Exception) {
                        // Không mở được camera: để người dùng quay về nhập tay.
                    }
                }, ContextCompat.getMainExecutor(ctx))
                previewView
            },
        )
        // Lưới 3x3 + chấm màu app đang nhận ra ở mỗi ô.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val side = GridSampler.GRID_FRACTION * size.width
            val cell = side / 3f
            val left = size.width / 2f - side / 2f
            val top = size.height / 2f - side / 2f
            drawRect(
                color = Color.White,
                topLeft = Offset(left, top),
                size = Size(side, side),
                style = Stroke(width = 3f),
            )
            for (i in 1..2) {
                drawLine(Color.White, Offset(left + i * cell, top), Offset(left + i * cell, top + side), 2f)
                drawLine(Color.White, Offset(left, top + i * cell), Offset(left + side, top + i * cell), 2f)
            }
            for (r in 0 until 3) {
                for (c in 0 until 3) {
                    val centre = Offset(left + (c + 0.5f) * cell, top + (r + 0.5f) * cell)
                    drawCircle(Color.Black, radius = cell * 0.2f, center = centre)
                    drawCircle(CUBE_COLORS[liveClass[r * 3 + c]], radius = cell * 0.17f, center = centre)
                }
            }
        }
    }
}
