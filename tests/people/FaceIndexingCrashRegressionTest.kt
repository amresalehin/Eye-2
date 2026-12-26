package com.amresalehin.emregallery.people.data

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.RectF
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.RawFaceDetection
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import com.amresalehin.emregallery.people.engine.YoloFaceModelManager
import com.amresalehin.emregallery.people.engine.YoloFacePipeline
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class FaceIndexingCrashRegressionTest {

    @Test
    fun alignFaceFallback_fullFrame112px_doesNotRecycleSourceOrReturnAliasedBitmap() {
        val size = YoloFaceConstants.FACE_INPUT_SIZE
        val source = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val det = RawFaceDetection(left = 0f, top = 0f, right = 1f, bottom = 1f, score = 0.95f)

        val aligned = YoloFacePipeline.alignFace(source, det)
        assertNotNull(aligned)
        assertNotSame(source, aligned)
        assertFalse("Source bitmap must not be recycled by alignFace", source.isRecycled)
        assertFalse("Aligned bitmap must not be recycled", aligned!!.isRecycled)
        assertEquals(size, aligned.width)
        assertEquals(size, aligned.height)

        source.recycle()
        assertFalse("Recycling source must not recycle aligned output", aligned.isRecycled)
        aligned.recycle()
    }

    @Test
    fun alignFace_recycledSource_returnsNullSafely() {
        val source = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
        source.recycle()
        val det = RawFaceDetection(left = 0.1f, top = 0.1f, right = 0.5f, bottom = 0.5f, score = 0.9f)

        assertNull(YoloFacePipeline.alignFace(source, det))
        assertNull(YoloFacePipeline.ensureSoftwareBitmap(source))
    }

    @Test
    fun ensureSoftwareBitmap_convertsRgb565WithoutRecyclingOriginal() {
        val src = Bitmap.createBitmap(64, 64, Bitmap.Config.RGB_565)
        val converted = YoloFacePipeline.ensureSoftwareBitmap(src)
        assertNotNull(converted)
        assertNotSame(src, converted)
        assertEquals(Bitmap.Config.ARGB_8888, converted!!.config)
        assertFalse(src.isRecycled)
        assertFalse(converted.isRecycled)
        converted.recycle()
        src.recycle()
    }

    @Test
    fun cropSquareFace_exact256FullFrame_returnsDistinctOwnedBitmap() {
        val size = FaceThumbnailFetcher.CROP_SIZE
        val source = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val fullBox = RectF(0f, 0f, 1f, 1f)

        val cropped = FaceThumbnailFetcher.cropSquareFace(source, fullBox, expansion = 1.65f, targetSize = size)
        assertNotNull(cropped)
        assertNotSame("cropSquareFace must not alias source bitmap", source, cropped)
        assertFalse(source.isRecycled)
        assertFalse(cropped!!.isRecycled)

        // Mimic FaceThumbnailFetcher.fetch finally block recycling decoded.bitmap
        source.recycle()
        assertFalse("Cropped avatar must remain usable after source is recycled", cropped.isRecycled)
        assertEquals(size, cropped.width)
        assertEquals(size, cropped.height)
        cropped.recycle()
    }

    @Test
    fun cropSquareFace_640pxAnd100px_neverRecyclesSource() {
        for (dim in listOf(640, 100)) {
            val source = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888)
            val box = RectF(0.2f, 0.2f, 0.8f, 0.8f)
            val cropped = FaceThumbnailFetcher.cropSquareFace(
                source,
                box,
                expansion = 1.65f,
                targetSize = FaceThumbnailFetcher.CROP_SIZE
            )
            assertNotNull(cropped)
            assertNotSame(source, cropped)
            assertFalse("Source ($dim px) must not be recycled", source.isRecycled)
            assertFalse("Cropped ($dim px) must not be recycled", cropped!!.isRecycled)
            assertEquals(FaceThumbnailFetcher.CROP_SIZE, cropped.width)
            assertEquals(FaceThumbnailFetcher.CROP_SIZE, cropped.height)
            cropped.recycle()
            source.recycle()
        }
    }

    @Test
    fun estimateSimilarityMatrix_withNaNOrInfiniteLandmarks_returnsNull() {
        val validDst = arrayOf(
            PointF(38.2946f, 51.6963f),
            PointF(73.5318f, 51.5014f),
            PointF(56.0252f, 71.7366f),
            PointF(41.5493f, 92.3655f),
            PointF(70.7299f, 92.2041f),
        )
        val nanSrc = arrayOf(
            PointF(Float.NaN, 50f),
            PointF(70f, 50f),
            PointF(55f, 70f),
            PointF(40f, 90f),
            PointF(70f, 90f),
        )
        val infSrc = arrayOf(
            PointF(Float.POSITIVE_INFINITY, 50f),
            PointF(70f, 50f),
            PointF(55f, 70f),
            PointF(40f, 90f),
            PointF(70f, 90f),
        )

        assertNull("NaN landmarks must return null matrix", YoloFacePipeline.estimateSimilarityMatrix(nanSrc, validDst))
        assertNull("Infinite landmarks must return null matrix", YoloFacePipeline.estimateSimilarityMatrix(infSrc, validDst))
    }

    @Test
    fun flattenFloatOutput_handlesNested3DFloatArraysWithoutBoxing() {
        val nested = arrayOf(
            arrayOf(
                floatArrayOf(1f, 2f, 3f),
                floatArrayOf(4f, 5f),
            ),
            arrayOf(
                floatArrayOf(6f),
            ),
        )
        val flat = YoloFacePipeline.flattenFloatOutput(nested)
        assertNotNull(flat)
        assertArrayEquals(floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f), flat, 0.0001f)
    }

    @Test
    fun verifyModelIntegrity_rejectsMissingOrCorruptFiles() {
        val context = RuntimeEnvironment.getApplication()
        YoloFaceModelManager.deleteModels(context)

        assertFalse("Missing model files must fail integrity check", YoloFaceModelManager.verifyModelIntegrity(context))

        val dir = YoloFaceModelManager.getModelDir(context)
        dir.mkdirs()
        YoloFaceModelManager.getDetectorFile(context).writeBytes(ByteArray(1024) { 0x11 })
        YoloFaceModelManager.getEmbedderFile(context).writeBytes(ByteArray(1024) { 0x22 })

        assertFalse("Corrupt model files must fail SHA-256 integrity check", YoloFaceModelManager.verifyModelIntegrity(context))
        YoloFaceModelManager.deleteModels(context)
    }

    @Test
    fun buffaloIsModelInstalled_rejectsTruncatedFiles() {
        val context = RuntimeEnvironment.getApplication()
        val dir = BuffaloLFaceEngine.getModelDir(context)
        dir.deleteRecursively()
        dir.mkdirs()

        // 2 MB each — previously passed the old 1 MB threshold, must now be rejected
        File(dir, "det_10g.onnx").writeBytes(ByteArray(2 * 1024 * 1024))
        File(dir, "w600k_r50.onnx").writeBytes(ByteArray(2 * 1024 * 1024))

        assertFalse("Truncated 2 MB Buffalo_L files must not pass isModelInstalled", BuffaloLFaceEngine.isModelInstalled(context))
        dir.deleteRecursively()
    }
}
