package com.amresalehin.emregallery.people.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ai.onnxruntime.OnnxValue
import java.io.Closeable
import java.nio.FloatBuffer
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Constants for the lightweight on-device YOLOv5n-Face + MobileFaceNet pipeline.
 */
object YoloFaceConstants {
    const val ENGINE_ID = "yolo_mobilefacenet"
    const val DISPLAY_NAME = "YOLO v5"
    const val MODEL_VERSION = "yolov5face_mbf_v1"
    const val MODEL_SUBDIR = "yolo_face_models"
    const val DETECTOR_FILENAME = "yolov5n_face.onnx"
    const val EMBEDDER_FILENAME = "mobilefacenet.onnx"

    const val YOLO_INPUT_SIZE = 640
    const val FACE_INPUT_SIZE = 112
    const val IOU_THRESHOLD = 0.4f
    const val DEFAULT_DETECTION_CONFIDENCE = 0.50f
    const val MIN_SHOW_SCORE = 0.75f
    const val MIN_QUALITY_FACE_SCORE = 0.80f
    const val LAPLACIAN_HARD_THRESHOLD = 10.0f
    const val REMOVE_SIDE_COLUMNS = 56
    const val DEFAULT_RECOGNITION_DISTANCE = 0.24f
    const val CONSERVATIVE_RECOGNITION_DISTANCE = 0.16f
    const val DEFAULT_MIN_GROUP_FACES = 2

    val IDEAL_5_LANDMARKS = arrayOf(
        PointF(38.2946f, 51.6963f), // left eye
        PointF(73.5318f, 51.5014f), // right eye
        PointF(56.0252f, 71.7366f), // nose
        PointF(41.5493f, 92.3655f), // left mouth
        PointF(70.7299f, 92.2041f)  // right mouth
    )
}

enum class FaceDirection { LEFT, RIGHT, STRAIGHT }

data class RawFaceDetection(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val score: Float,
    val landmarks: List<PointF> = emptyList(),
    val embedding: FloatArray = FloatArray(0),
    val blurValue: Float = 10_000f,
    val isSideways: Boolean = false
) {
    constructor(faceIndex: Int, bounds: android.graphics.RectF) : this(
        left = bounds.left,
        top = bounds.top,
        right = bounds.right,
        bottom = bounds.bottom,
        score = 1f
    )

    val box: RectF get() = RectF(left, top, right, bottom)
    val isBadQuality: Boolean
        get() = blurValue < YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD ||
            score < YoloFaceConstants.MIN_QUALITY_FACE_SCORE ||
            isSideways
}

data class DetailedDownloadProgress(
    val bytesReceived: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = 0L,
    val stage: String = "downloading"
) {
    val percentage: Int
        get() = if (totalBytes > 0) ((bytesReceived * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
}

interface FaceEngine : Closeable {
    val engineId: String
    val displayName: String
    val modelVersion: String
    fun detectAndEmbed(bitmap: Bitmap, minScore: Float = YoloFaceConstants.DEFAULT_DETECTION_CONFIDENCE): List<RawFaceDetection>
    fun embedManualCrop(bitmap: Bitmap, box: RectF): FloatArray?
    fun embedFaces(
        @Suppress("UNUSED_PARAMETER") imageUri: android.net.Uri,
        detections: List<RawFaceDetection>
    ): List<RawFaceDetection> = detections
}

data class FaceClusteringStrategyInfo(
    val strategyVersion: String = FaceClustering.STRATEGY_VERSION
)

interface FaceEngineFactory {
    val engineId: String
    val displayName: String
    val modelVersion: String
    val clusteringStrategy: FaceClusteringStrategyInfo
        get() = FaceClusteringStrategyInfo(FaceClustering.STRATEGY_VERSION)
    fun isInstalled(context: Context): Boolean
    fun create(context: Context): FaceEngine
    fun create(context: Context, @Suppress("UNUSED_PARAMETER") detectionThreshold: Float): FaceEngine = create(context)
    suspend fun downloadModel(
        context: Context,
        force: Boolean = false,
        onStage: (String) -> Unit = {},
        onDetailedProgress: (DetailedDownloadProgress) -> Unit = {}
    ): Result<Unit>
}

object FaceEngineRegistry {
    private val factories = LinkedHashMap<String, FaceEngineFactory>()

    @Volatile
    var activeId: String = YoloFaceConstants.ENGINE_ID

    fun register(factory: FaceEngineFactory) {
        factories[factory.engineId] = factory
    }

    fun getFactory(engineId: String = activeId): FaceEngineFactory {
        return factories[engineId]
            ?: if (engineId == BuffaloLFaceEngine.ENGINE_ID) BuffaloLFaceEngineFactory else YoloFaceEngineFactory
    }

    fun allFactories(): List<FaceEngineFactory> =
        if (factories.isEmpty()) listOf(YoloFaceEngineFactory, BuffaloLFaceEngineFactory) else factories.values.toList()
}

object YoloFaceEngineFactory : FaceEngineFactory {
    override val engineId: String = YoloFaceConstants.ENGINE_ID
    override val displayName: String = YoloFaceConstants.DISPLAY_NAME
    override val modelVersion: String = YoloFaceConstants.MODEL_VERSION

    override fun isInstalled(context: Context): Boolean = YoloFaceModelManager.isInstalled(context)

    override fun create(context: Context): FaceEngine = YoloFacePipeline(context.applicationContext)

    override suspend fun downloadModel(
        context: Context,
        force: Boolean,
        onStage: (String) -> Unit,
        onDetailedProgress: (DetailedDownloadProgress) -> Unit
    ): Result<Unit> = YoloFaceModelManager.downloadModels(context, force, onStage, onDetailedProgress)
}

enum class FaceProcessingOperation {
    INDEXING,
    SCANNING,
    RESCANNING,
    CLUSTERING,
    GROUPING,
    DOWNLOAD,
    MODEL_DOWNLOAD,
    FACE_DB_MUTATION,
    RESET
}

object FaceProcessingCoordinator {
    private val active = java.util.concurrent.atomic.AtomicReference<FaceProcessingOperation?>(null)
    private val _isProcessingActive = kotlinx.coroutines.flow.MutableStateFlow(false)
    val isProcessingActive: kotlinx.coroutines.flow.StateFlow<Boolean> = _isProcessingActive

    class Handle internal constructor(private val op: FaceProcessingOperation) : Closeable {
        override fun close() {
            active.compareAndSet(op, null)
            _isProcessingActive.value = active.get() != null
        }
    }

    fun init(@Suppress("UNUSED_PARAMETER") context: Context) {
        refreshState()
    }

    fun refreshState() {
        _isProcessingActive.value = active.get() != null
    }

    fun isBusy(@Suppress("UNUSED_PARAMETER") context: Context? = null): Boolean = active.get() != null

    fun currentOperation(): FaceProcessingOperation? = active.get()

    fun tryAcquire(op: FaceProcessingOperation): Handle? =
        if (active.compareAndSet(null, op)) {
            _isProcessingActive.value = true
            Handle(op)
        } else null

    fun beginOperation(
        @Suppress("UNUSED_PARAMETER") operationId: String = "",
        type: FaceProcessingOperation = FaceProcessingOperation.INDEXING,
        @Suppress("UNUSED_PARAMETER") engineId: String? = null,
        @Suppress("UNUSED_PARAMETER") description: String = ""
    ): Handle {
        active.set(type)
        _isProcessingActive.value = true
        return Handle(type)
    }

    inline fun <T> runIfIdle(block: () -> T): T? =
        if (isBusy()) null else block()
}

class YoloFacePipeline(context: Context) : FaceEngine {

    private val appContext: Context = context.applicationContext
    override val engineId: String = YoloFaceConstants.ENGINE_ID
    override val displayName: String = YoloFaceConstants.DISPLAY_NAME
    override val modelVersion: String = YoloFaceConstants.MODEL_VERSION

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val sessionLock = ReentrantReadWriteLock()
    @Volatile
    private var isClosed: Boolean = false
    private val detectorSession: OrtSession
    private val embedderSession: OrtSession
    private val detectorInputName: String
    private val embedderInputName: String
    private val embedderIsNchw: Boolean

    init {
        check(YoloFaceModelManager.verifyModelIntegrity(appContext)) {
            "YOLO face model files are missing or corrupted. Please re-download the face models."
        }
        var det: OrtSession? = null
        var emb: OrtSession? = null
        try {
            createSafeSessionOptions(appContext).use { opts ->
                det = env.createSession(YoloFaceModelManager.getDetectorFile(appContext).absolutePath, opts)
                emb = env.createSession(YoloFaceModelManager.getEmbedderFile(appContext).absolutePath, opts)
            }
            detectorSession = det!!
            embedderSession = emb!!
            detectorInputName = detectorSession.inputNames.firstOrNull()
                ?: error("YOLOv5 detector model has no inputs")
            embedderInputName = embedderSession.inputNames.firstOrNull()
                ?: error("MobileFaceNet embedder model has no inputs")
            val embedShape = (embedderSession.inputInfo[embedderInputName]?.info as? ai.onnxruntime.TensorInfo)?.shape
            embedderIsNchw = embedShape != null && embedShape.size == 4 && embedShape[1] == 3L
        } catch (t: Throwable) {
            runCatching { emb?.close() }
            runCatching { det?.close() }
            throw t
        }
    }

    override fun detectAndEmbed(bitmap: Bitmap, minScore: Float): List<RawFaceDetection> {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return emptyList()
        val softwareBitmap = ensureSoftwareBitmap(bitmap) ?: return emptyList()
        try {
            val rawBoxes = detectFaces(softwareBitmap, minScore.coerceIn(0.15f, 0.95f))
            if (rawBoxes.isEmpty()) return emptyList()

            return rawBoxes.mapNotNull { det ->
                val aligned = alignFace(softwareBitmap, det) ?: return@mapNotNull null
                try {
                    val direction = estimateFaceDirection(det.landmarks)
                    val blur = computeLaplacianVariance(aligned, direction)
                    val embedding = embedAlignedFace(aligned) ?: return@mapNotNull null
                    det.copy(
                        embedding = embedding,
                        blurValue = blur,
                        isSideways = direction != FaceDirection.STRAIGHT
                    )
                } finally {
                    if (aligned !== softwareBitmap && !aligned.isRecycled) aligned.recycle()
                }
            }
        } finally {
            if (softwareBitmap !== bitmap && !softwareBitmap.isRecycled) softwareBitmap.recycle()
        }
    }

    override fun embedManualCrop(bitmap: Bitmap, box: RectF): FloatArray? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val softwareBitmap = ensureSoftwareBitmap(bitmap) ?: return null
        try {
            val left = (box.left * softwareBitmap.width).toInt().coerceIn(0, softwareBitmap.width - 1)
            val top = (box.top * softwareBitmap.height).toInt().coerceIn(0, softwareBitmap.height - 1)
            val right = (box.right * softwareBitmap.width).toInt().coerceIn(left + 1, softwareBitmap.width)
            val bottom = (box.bottom * softwareBitmap.height).toInt().coerceIn(top + 1, softwareBitmap.height)
            val crop = Bitmap.createBitmap(softwareBitmap, left, top, right - left, bottom - top)
            val scaled = try {
                Bitmap.createScaledBitmap(crop, YoloFaceConstants.FACE_INPUT_SIZE, YoloFaceConstants.FACE_INPUT_SIZE, true)
            } catch (t: Throwable) {
                if (crop !== softwareBitmap && !crop.isRecycled) crop.recycle()
                throw t
            }
            if (crop !== softwareBitmap && crop !== scaled && !crop.isRecycled) {
                crop.recycle()
            }
            return try {
                embedAlignedFace(scaled)
            } finally {
                if (scaled !== softwareBitmap && !scaled.isRecycled) scaled.recycle()
            }
        } finally {
            if (softwareBitmap !== bitmap && !softwareBitmap.isRecycled) softwareBitmap.recycle()
        }
    }

    override fun embedFaces(
        imageUri: android.net.Uri,
        detections: List<RawFaceDetection>
    ): List<RawFaceDetection> {
        if (detections.isEmpty()) return emptyList()
        val decoded = FaceImageDecoder.decodeOrientedImage(appContext, imageUri, maxDimension = 1280)
            ?: return detections
        return try {
            detections.map { det ->
                val emb = embedManualCrop(decoded.bitmap, det.box)
                if (emb != null && emb.isNotEmpty()) det.copy(embedding = emb) else det
            }
        } finally {
            decoded.bitmap.recycle()
        }
    }

    private fun detectFaces(bitmap: Bitmap, minScore: Float): List<RawFaceDetection> {
        val inputSize = YoloFaceConstants.YOLO_INPUT_SIZE
        val scale = min(inputSize.toFloat() / bitmap.width, inputSize.toFloat() / bitmap.height)
        val newW = max(1, (bitmap.width * scale).toInt())
        val newH = max(1, (bitmap.height * scale).toInt())
        val padX = (inputSize - newW) / 2f
        val padY = (inputSize - newH) / 2f

        val letterboxed = Bitmap.createBitmap(inputSize, inputSize, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(inputSize * inputSize)
        try {
            val canvas = Canvas(letterboxed)
            canvas.drawColor(Color.rgb(114, 114, 114))
            val resized = if (bitmap.width == newW && bitmap.height == newH) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, newW, newH, true)
            }
            try {
                canvas.drawBitmap(resized, padX, padY, Paint(Paint.FILTER_BITMAP_FLAG))
            } finally {
                if (resized !== bitmap && !resized.isRecycled) resized.recycle()
            }
            letterboxed.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        } finally {
            if (!letterboxed.isRecycled) letterboxed.recycle()
        }

        val plane = inputSize * inputSize
        val inputData = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val px = pixels[i]
            inputData[i] = ((px ushr 16) and 0xFF) / 255f
            inputData[plane + i] = ((px ushr 8) and 0xFF) / 255f
            inputData[2 * plane + i] = (px and 0xFF) / 255f
        }

        val shape = longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong())
        val detections = ArrayList<RawFaceDetection>()
        val raw = sessionLock.read {
            if (isClosed) return emptyList()
            OnnxTensor.createTensor(env, FloatBuffer.wrap(inputData), shape).use { tensor ->
                detectorSession.run(mapOf(detectorInputName to tensor)).use { result ->
                    extractFloatArray(result[0])
                }
            }
        } ?: return emptyList()
        val rowLen = 16
        val rows = raw.size / rowLen
        for (r in 0 until rows) {
            val base = r * rowLen
            val score = raw[base + 4] * raw[base + 15]
            if (!score.isFinite() || score < minScore) continue

            val cx = raw[base]
            val cy = raw[base + 1]
            val w = raw[base + 2]
            val h = raw[base + 3]
            if (!cx.isFinite() || !cy.isFinite() || !w.isFinite() || !h.isFinite()) continue
            val cl = (((cx - w / 2f) - padX) / scale / bitmap.width).coerceIn(0f, 1f)
            val ct = (((cy - h / 2f) - padY) / scale / bitmap.height).coerceIn(0f, 1f)
            val cr = (((cx + w / 2f) - padX) / scale / bitmap.width).coerceIn(0f, 1f)
            val cb = (((cy + h / 2f) - padY) / scale / bitmap.height).coerceIn(0f, 1f)
            if (cr - cl <= 0.01f || cb - ct <= 0.01f) continue

            var landmarksValid = true
            val landmarks = ArrayList<PointF>(5)
            for (k in 0 until 5) {
                val rawLx = raw[base + 5 + k * 2]
                val rawLy = raw[base + 6 + k * 2]
                if (!rawLx.isFinite() || !rawLy.isFinite()) {
                    landmarksValid = false
                    break
                }
                val lx = ((rawLx - padX) / scale / bitmap.width).coerceIn(0f, 1f)
                val ly = ((rawLy - padY) / scale / bitmap.height).coerceIn(0f, 1f)
                landmarks.add(PointF(lx, ly))
            }
            detections.add(RawFaceDetection(cl, ct, cr, cb, score, if (landmarksValid) landmarks else emptyList()))
        }

        return greedyNms(detections, YoloFaceConstants.IOU_THRESHOLD)
    }

    private fun embedAlignedFace(aligned: Bitmap): FloatArray? {
        val size = YoloFaceConstants.FACE_INPUT_SIZE
        val pixels = IntArray(size * size)
        aligned.getPixels(pixels, 0, size, 0, 0, size, size)

        val plane = size * size
        val input = FloatArray(3 * plane)
        if (embedderIsNchw) {
            for (i in 0 until plane) {
                val px = pixels[i]
                input[i] = (((px ushr 16) and 0xFF) - 127.5f) / 127.5f
                input[plane + i] = (((px ushr 8) and 0xFF) - 127.5f) / 127.5f
                input[2 * plane + i] = ((px and 0xFF) - 127.5f) / 127.5f
            }
        } else {
            for (i in 0 until plane) {
                val px = pixels[i]
                val base = i * 3
                input[base] = (((px ushr 16) and 0xFF) - 127.5f) / 127.5f
                input[base + 1] = (((px ushr 8) and 0xFF) - 127.5f) / 127.5f
                input[base + 2] = ((px and 0xFF) - 127.5f) / 127.5f
            }
        }
        val shape = if (embedderIsNchw) {
            longArrayOf(1, 3, size.toLong(), size.toLong())
        } else {
            longArrayOf(1, size.toLong(), size.toLong(), 3)
        }

        val vec = sessionLock.read {
            if (isClosed) return null
            OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
                embedderSession.run(mapOf(embedderInputName to tensor)).use { result ->
                    extractFloatArray(result[0])
                }
            }
        } ?: return null
        if (vec.isEmpty() || vec.any { !it.isFinite() }) return null
        return l2Normalize(vec)
    }

    override fun close() {
        sessionLock.write {
            if (isClosed) return
            isClosed = true
            runCatching { detectorSession.close() }
            runCatching { embedderSession.close() }
        }
    }

    companion object {
        internal fun isConstrainedDevice(context: Context): Boolean {
            val is32Bit = !runCatching { Process.is64Bit() }.getOrDefault(true)
            val am = runCatching { context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager }.getOrNull()
            val totalMem = runCatching {
                val info = ActivityManager.MemoryInfo()
                am?.getMemoryInfo(info)
                info.totalMem
            }.getOrDefault(0L)
            val isLowRam = (am?.isLowRamDevice == true) || (totalMem in 1L..(3_000L * 1024L * 1024L))
            return is32Bit || isLowRam
        }

        internal fun createSafeSessionOptions(context: Context, largeModel: Boolean = false): OrtSession.SessionOptions {
            val constrained = isConstrainedDevice(context)
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val intraThreads = if (constrained || largeModel) {
                min(2, max(1, cores / 2))
            } else {
                max(1, min(3, cores / 2))
            }
            return OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(intraThreads)
                setInterOpNumThreads(1)
                // Always disable ONNX Runtime's CPU Arena Allocator and memory pattern optimization
                // for background face indexing: the arena retains power-of-2 native slabs across
                // photos and can trigger Android LMK SIGKILL even on 4-6 GB devices.
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                setMemoryPatternOptimization(false)
                setCPUArenaAllocator(false)
                runCatching { addConfigEntry("session.set_denormal_as_zero", "1") }
            }
        }

        internal fun ensureSoftwareBitmap(bitmap: Bitmap): Bitmap? {
            if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
            val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                bitmap.config == Bitmap.Config.HARDWARE
            return if (isHardware || bitmap.config != Bitmap.Config.ARGB_8888) {
                runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
            } else {
                bitmap
            }
        }

        fun alignFace(source: Bitmap, detection: RawFaceDetection): Bitmap? {
            if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
            val size = YoloFaceConstants.FACE_INPUT_SIZE
            if (detection.landmarks.size != 5) {
                val l = (detection.left * source.width).toInt().coerceIn(0, source.width - 1)
                val t = (detection.top * source.height).toInt().coerceIn(0, source.height - 1)
                val r = (detection.right * source.width).toInt().coerceIn(l + 1, source.width)
                val b = (detection.bottom * source.height).toInt().coerceIn(t + 1, source.height)
                val crop = Bitmap.createBitmap(source, l, t, r - l, b - t)
                val scaled = try {
                    Bitmap.createScaledBitmap(crop, size, size, true)
                } catch (t: Throwable) {
                    if (crop !== source && !crop.isRecycled) crop.recycle()
                    throw t
                }
                if (crop !== source && crop !== scaled && !crop.isRecycled) {
                    crop.recycle()
                }
                return if (scaled === source) {
                    scaled.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    scaled
                }
            }

            val src = Array(5) { i ->
                PointF(detection.landmarks[i].x * source.width, detection.landmarks[i].y * source.height)
            }
            val matrix = estimateSimilarityMatrix(src, YoloFaceConstants.IDEAL_5_LANDMARKS) ?: return null
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            return out
        }

        fun estimateSimilarityMatrix(src: Array<PointF>, dst: Array<PointF>): Matrix? {
            if (src.size != dst.size || src.size < 2) return null
            val n = src.size.toDouble()
            var sx = 0.0; var sy = 0.0; var dx = 0.0; var dy = 0.0
            for (i in src.indices) {
                val px = src[i].x
                val py = src[i].y
                val qx = dst[i].x
                val qy = dst[i].y
                if (!px.isFinite() || !py.isFinite() || !qx.isFinite() || !qy.isFinite()) return null
                sx += px; sy += py
                dx += qx; dy += qy
            }
            sx /= n; sy /= n; dx /= n; dy /= n

            var srcVar = 0.0
            var a = 0.0
            var b = 0.0
            for (i in src.indices) {
                val xs = src[i].x - sx
                val ys = src[i].y - sy
                val xd = dst[i].x - dx
                val yd = dst[i].y - dy
                srcVar += xs * xs + ys * ys
                a += xs * xd + ys * yd
                b += xs * yd - ys * xd
            }
            if (!srcVar.isFinite() || srcVar < 1e-6) return null
            val sCos = (a / srcVar).toFloat()
            val sSin = (b / srcVar).toFloat()
            val tx = (dx - (sCos * sx - sSin * sy)).toFloat()
            val ty = (dy - (sSin * sx + sCos * sy)).toFloat()
            if (!sCos.isFinite() || !sSin.isFinite() || !tx.isFinite() || !ty.isFinite()) return null

            return Matrix().apply {
                setValues(floatArrayOf(sCos, -sSin, tx, sSin, sCos, ty, 0f, 0f, 1f))
            }
        }

        fun estimateFaceDirection(landmarks: List<PointF>): FaceDirection {
            if (landmarks.size < 3) return FaceDirection.STRAIGHT
            val leftEyeX = landmarks[0].x
            val rightEyeX = landmarks[1].x
            val noseX = landmarks[2].x
            val eyeSpan = abs(rightEyeX - leftEyeX)
            if (eyeSpan < 1e-5f) return FaceDirection.STRAIGHT
            val minEye = min(leftEyeX, rightEyeX)
            val maxEye = max(leftEyeX, rightEyeX)
            return when {
                noseX < minEye + eyeSpan * 0.15f -> FaceDirection.LEFT
                noseX > maxEye - eyeSpan * 0.15f -> FaceDirection.RIGHT
                else -> FaceDirection.STRAIGHT
            }
        }

        fun computeLaplacianVariance(aligned112: Bitmap, direction: FaceDirection): Float {
            val w = aligned112.width
            val h = aligned112.height
            if (w < 4 || h < 4) return 0f
            val xStart = if (direction == FaceDirection.LEFT) min(YoloFaceConstants.REMOVE_SIDE_COLUMNS, w - 3) else 0
            val xEnd = if (direction == FaceDirection.RIGHT) max(3, w - YoloFaceConstants.REMOVE_SIDE_COLUMNS) else w
            val cw = xEnd - xStart
            if (cw < 3) return 0f

            val pixels = IntArray(w * h)
            aligned112.getPixels(pixels, 0, w, 0, 0, w, h)
            val gray = FloatArray(cw * h)
            for (y in 0 until h) {
                val rowOff = y * w
                val outOff = y * cw
                for (x in 0 until cw) {
                    val px = pixels[rowOff + xStart + x]
                    gray[outOff + x] = 0.299f * ((px ushr 16) and 0xFF) +
                        0.587f * ((px ushr 8) and 0xFF) +
                        0.114f * (px and 0xFF)
                }
            }

            var sum = 0.0
            var sumSq = 0.0
            var count = 0
            for (y in 1 until h - 1) {
                for (x in 1 until cw - 1) {
                    val idx = y * cw + x
                    val lap = (gray[idx - cw] + gray[idx + cw] + gray[idx - 1] + gray[idx + 1] - 4f * gray[idx]).toDouble()
                    sum += lap
                    sumSq += lap * lap
                    count++
                }
            }
            if (count == 0) return 0f
            val mean = sum / count
            return max(0.0, (sumSq / count) - mean * mean).toFloat()
        }

        fun greedyNms(detections: List<RawFaceDetection>, iouThreshold: Float): List<RawFaceDetection> {
            val sorted = detections.sortedByDescending { it.score }
            val kept = ArrayList<RawFaceDetection>(sorted.size)
            for (cand in sorted) {
                if (kept.none { iou(it, cand) > iouThreshold }) {
                    kept.add(cand)
                }
            }
            return kept
        }

        fun iou(a: RawFaceDetection, b: RawFaceDetection): Float {
            val ix1 = max(a.left, b.left)
            val iy1 = max(a.top, b.top)
            val ix2 = min(a.right, b.right)
            val iy2 = min(a.bottom, b.bottom)
            val inter = max(0f, ix2 - ix1) * max(0f, iy2 - iy1)
            if (inter <= 0f) return 0f
            val areaA = max(0f, a.right - a.left) * max(0f, a.bottom - a.top)
            val areaB = max(0f, b.right - b.left) * max(0f, b.bottom - b.top)
            val union = areaA + areaB - inter
            return if (union > 0f) inter / union else 0f
        }

        fun l2Normalize(vec: FloatArray): FloatArray {
            var normSq = 0.0
            for (v in vec) normSq += v * v
            val norm = sqrt(normSq).toFloat()
            if (norm <= 1e-12f) return vec
            return FloatArray(vec.size) { vec[it] / norm }
        }

        internal fun extractFloatArray(onnxValue: OnnxValue?): FloatArray? {
            if (onnxValue == null) return null
            if (onnxValue is OnnxTensor) {
                val buf = runCatching { onnxValue.floatBuffer }.getOrNull()
                if (buf != null) {
                    val view = buf.duplicate()
                    view.rewind()
                    val out = FloatArray(view.remaining())
                    view.get(out)
                    return out
                }
            }
            return flattenFloatOutput(runCatching { onnxValue.value }.getOrNull())
        }

        internal fun flattenFloatOutput(value: Any?): FloatArray? = when (value) {
            is FloatArray -> value
            is Array<*> -> {
                fun countFloats(node: Any?): Int = when (node) {
                    is FloatArray -> node.size
                    is Array<*> -> {
                        var sum = 0
                        for (child in node) sum += countFloats(child)
                        sum
                    }
                    else -> 0
                }
                val total = countFloats(value)
                val out = FloatArray(total)
                var offset = 0
                fun copyInto(node: Any?) {
                    when (node) {
                        is FloatArray -> {
                            System.arraycopy(node, 0, out, offset, node.size)
                            offset += node.size
                        }
                        is Array<*> -> for (child in node) copyInto(child)
                    }
                }
                copyInto(value)
                out
            }
            else -> null
        }
    }
}
