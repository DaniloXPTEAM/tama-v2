package ai.tama.pet

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import io.github.nanomuse.pet.PetStage
import kotlin.math.abs

/** Landmarks on the existing transparent Habitat illustrations, not on custom avatars. */
internal class PipRig(private val bitmap: Bitmap, stage: PetStage) {
    private data class Eye(val x: Float, val y: Float, val rx: Float, val ry: Float)
    private data class Art(val left: Eye, val right: Eye, val mouthX: Float, val mouthY: Float, val side: Float)

    private val art = when (stage) {
        PetStage.AWAKENING -> Art(Eye(44f, 127f, 12f, 18f), Eye(129f, 132f, 18f, 19f), 77f, 165f, 1f)
        PetStage.DISCOVERY -> Art(Eye(63f, 136f, 13f, 18f), Eye(141f, 138f, 17f, 19f), 91f, 175f, 1f)
        PetStage.LEARNING -> Art(Eye(26f, 129f, 9f, 13f), Eye(94f, 131f, 14f, 16f), 48f, 164f, 1f)
        PetStage.COMPANION -> Art(Eye(21f, 121f, 8f, 14f), Eye(90f, 123f, 15f, 16f), 49f, 155f, 1f)
        PetStage.EXPLORER -> Art(Eye(240f, 121f, 16f, 17f), Eye(311f, 121f, 8f, 16f), 281f, 155f, -1f)
        PetStage.EVOLVED -> Art(Eye(15f, 107f, 6f, 13f), Eye(78f, 108f, 13f, 15f), 40f, 141f, 1f)
    }
    private val width = bitmap.width.toFloat()
    private val height = bitmap.height.toFloat()
    private val base = FloatArray(2 * VERTICES)
    private val vertices = FloatArray(2 * VERTICES)
    private val head = FloatArray(VERTICES)
    private val eye = FloatArray(VERTICES)
    private val lidDy = FloatArray(VERTICES)
    private val wing = FloatArray(VERTICES)
    private val tail = FloatArray(VERTICES)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val mouth = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF674524.toInt() }
    // Keep the mesh on a bounded software raster. The window sees only a regular bitmap blit,
    // rather than a hardware mesh recorded and submitted again for each change of expression.
    private val raster = Bitmap.createBitmap(bitmap.width + 2 * PAD, bitmap.height + 2 * PAD, Bitmap.Config.ARGB_8888)
        .apply { density = Bitmap.DENSITY_NONE }
    private val rasterCanvas = Canvas(raster).apply { translate(PAD.toFloat(), PAD.toFloat()) }
    private var lastHeadX = Float.POSITIVE_INFINITY
    private var lastHeadY = 0f
    private var lastGazeX = 0f
    private var lastGazeY = 0f
    private var lastWing = 0f
    private var lastTail = 0f
    private var lastClose = 0f

    init {
        for (i in 0 until VERTICES) {
            val x = width * (i % (COLS + 1)) / COLS
            val y = height * (i / (COLS + 1)) / ROWS
            base[i * 2] = x
            base[i * 2 + 1] = y
            val h = y / height
            head[i] = 1f - PipMotion.smooth((h - .37f) / .18f)
            val a = influence(x, y, art.left)
            val b = influence(x, y, art.right)
            eye[i] = maxOf(a, b)
            lidDy[i] = if (a > b) a * (art.left.y - y) else b * (art.right.y - y)
            val side = if (art.side < 0f) 1f - x / width else x / width
            val reach = PipMotion.smooth((side - .62f) / .35f)
            wing[i] = reach * PipMotion.smooth((h - .36f) / .18f) * (1f - PipMotion.smooth((h - .63f) / .18f))
            tail[i] = reach * PipMotion.smooth((h - .68f) / .13f) * (1f - PipMotion.smooth((h - .87f) / .13f))
        }
    }

    private fun influence(x: Float, y: Float, eye: Eye): Float =
        (1f - PipMotion.smooth((abs(x - eye.x) - eye.rx) / (eye.rx + 5f))) *
            (1f - PipMotion.smooth((abs(y - eye.y) - eye.ry) / (eye.ry + 9f)))

    private fun updateRaster(frame: PipFrame, lid: Float) {
        val headX = frame.headX * width
        val headY = frame.headY * height
        val gazeX = frame.gazeX * width * .012f * (1f - lid)
        val gazeY = frame.gazeY * height * .005f * (1f - lid)
        val close = lid.coerceIn(0f, 1f) * .94f
        // The whole body still breathes every tick. Only deform the texture again when a
        // local change reaches a fraction of a source pixel; otherwise reuse the last raster.
        if (abs(headX - lastHeadX) < .25f && abs(headY - lastHeadY) < .25f &&
            abs(gazeX - lastGazeX) < .25f && abs(gazeY - lastGazeY) < .25f &&
            abs(frame.wing - lastWing) < .024f && abs(frame.tail - lastTail) < .027f &&
            abs(close - lastClose) < .018f) return
        lastHeadX = headX
        lastHeadY = headY
        lastGazeX = gazeX
        lastGazeY = gazeY
        lastWing = frame.wing
        lastTail = frame.tail
        lastClose = close
        val wingDy = frame.wing * height * .032f
        val tailDy = frame.tail * height * .027f
        val wingDx = frame.wing * width * .026f * art.side
        val tailDx = frame.tail * width * .022f * art.side
        for (i in 0 until VERTICES) {
            vertices[i * 2] = base[i * 2] + head[i] * headX + eye[i] * gazeX + wing[i] * wingDx + tail[i] * tailDx
            vertices[i * 2 + 1] = base[i * 2 + 1] + head[i] * headY + eye[i] * gazeY +
                lidDy[i] * close - wing[i] * wingDy + tail[i] * tailDy
        }
        raster.eraseColor(0)
        rasterCanvas.drawBitmapMesh(bitmap, COLS, ROWS, vertices, 0, null, 0, paint)
    }

    /** Fixed vectors and one reusable raster: no decoding or buffer allocation per frame. */
    fun draw(canvas: Canvas, viewWidth: Float, viewHeight: Float, frame: PipFrame, lid: Float) {
        updateRaster(frame, lid)
        val fit = minOf(viewWidth / width, viewHeight / height)
        val saved = canvas.save()
        canvas.translate(viewWidth * .5f + frame.shift * viewHeight, viewHeight * (1f - frame.lift))
        canvas.rotate(frame.tilt)
        canvas.scale(fit * (1f + .44f * frame.stretch), fit * (1f + frame.stretch))
        canvas.translate(-width * .5f, -height)
        canvas.drawBitmap(raster, -PAD.toFloat(), -PAD.toFloat(), paint)
        if (frame.yawn > .02f) {
            val x = art.mouthX + lastHeadX
            val y = art.mouthY + lastHeadY + frame.yawn * 2f
            val rx = width * (.014f + .014f * frame.yawn)
            val ry = height * (.003f + .012f * frame.yawn)
            mouth.alpha = (200 * frame.yawn).toInt()
            canvas.drawOval(x - rx, y - ry, x + rx, y + ry, mouth)
        }
        canvas.restoreToCount(saved)
    }

    companion object {
        private const val PAD = 24
        private const val COLS = 42
        private const val ROWS = 56
        const val VERTICES = (COLS + 1) * (ROWS + 1)
        const val GRID_BYTES = (2 + 2 + 5) * VERTICES * 4
    }
}
