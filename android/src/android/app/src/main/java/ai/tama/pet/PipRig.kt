package ai.tama.pet

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import io.github.nanomuse.pet.PetStage
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

/** Only the Test Habitat loads these derived textures. The approved paintings stay untouched. */
internal class PipRig private constructor(atlas: Bitmap, art: JSONObject) {
    private val width = art.getJSONArray("size").f(0)
    private val height = art.getJSONArray("size").f(1)
    private val root = art.getJSONArray("root")
    private val neck = art.getJSONArray("neck")
    private val eyes = art.getJSONArray("eyes")
    private val mouth = art.getJSONArray("mouth")
    private val tail = art.getJSONArray("tail")
    private val wing = art.getJSONArray("wing")
    private val body = Skin(Bitmap.createBitmap(atlas, 0, 0, width.toInt(), height.toInt()), COLS, ROWS)
    private val tailJoint = art.optJSONObject("tail_join")?.let { JointTexture(atlas, it) }
    private val legs = art.getJSONArray("legs").let { list -> Array(list.length()) { Leg(atlas, list.getJSONObject(it)) } }
    private val hipY = legs.minOf { it.joint }
    private val fourPaws = legs.size == 4
    private val seatHip = legs.minOf { it.supportLength } * (if (fourPaws) .35f else .40f)
    private val crouchHip = legs.minOf { it.supportLength } * .24f
    private val seatChest = height * (if (fourPaws) .086f else .146f)
    private val crouchChest = height * .069f
    private val neckY = neck.f(1)
    private val floorY = root.f(1)
    private val backward = if (neck.f(0) < root.f(0)) 1f else -1f
    val feet = legs.map { PipFoot((it.soleX - root.f(0)) / height, (it.soleY - root.f(1)) / height) }
    private val ankles = legs.map { it.skin.texture.width / height }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF684329.toInt() }
    private val tongue = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFCF8E72.toInt() }

    private val headWeights = FloatArray(BODY_VERTICES)
    private val bodyWeights = FloatArray(BODY_VERTICES)
    private val eyelids = FloatArray(BODY_VERTICES)
    private val gaze = FloatArray(BODY_VERTICES)
    private val tailWeights = FloatArray(BODY_VERTICES)
    private val wingWeights = FloatArray(BODY_VERTICES)
    private val seatRows = FloatArray(ROWS + 1) { sag(it * height / ROWS, seatHip, seatChest) }
    private val crouchRows = FloatArray(ROWS + 1) { sag(it * height / ROWS, crouchHip, crouchChest) }

    init {
        for (leg in legs) leg.weldRest(
            seat = { sag(it, seatHip, seatChest) },
            crouch = { sag(it, crouchHip, crouchChest) },
        )
        val leftEye = eyes.getJSONArray(0)
        val rightEye = eyes.getJSONArray(1)
        for (i in 0 until BODY_VERTICES) {
            val x = body.base[2 * i]
            val y = body.base[2 * i + 1]
            val a = eyeWeight(x, y, leftEye)
            val b = eyeWeight(x, y, rightEye)
            gaze[i] = maxOf(a, b)
            eyelids[i] = if (a > b) a * (leftEye.f(1) - y) else b * (rightEye.f(1) - y)
            val neckFalloff = if (legs.size == 4) 1f - smooth((x - neck.f(0) - 30f) / 42f) else 1f
            headWeights[i] = (1f - smooth((y - neck.f(1) + 10f) / 45f)) * neckFalloff
            bodyWeights[i] = 1f - smooth((y - hipY + height * .20f) / (height * .20f))
            tailWeights[i] = reach(x, y, tail, .22f, .26f)
            wingWeights[i] = reach(x, y, wing, .15f, .25f) * (1f - headWeights[i] * .75f)
        }
    }

    private fun eyeWeight(x: Float, y: Float, eye: JSONArray): Float =
        (1f - smooth((abs(x - eye.f(0)) - eye.f(2)) / (eye.f(2) + 6f))) *
            (1f - smooth((abs(y - eye.f(1)) - eye.f(3)) / (eye.f(3) + 8f)))

    private fun reach(x: Float, y: Float, part: JSONArray, top: Float, bottom: Float): Float {
        val x0 = part.f(0)
        val y0 = part.f(1)
        val x1 = part.f(2)
        val y1 = part.f(3)
        val u = ((x - x0) / (x1 - x0)).coerceIn(0f, 1f)
        val along = y0 + (y1 - y0) * u
        val range = height * if (y < along) top else bottom
        return smooth(u) * (1f - smooth(abs(y - along) / range))
    }

    fun pawWidth(index: Int): Float = ankles[index]

    /** Two meshes types: pinned pelvis and independent hip/knee/sole skins. No per-tick raster. */
    fun draw(canvas: Canvas, viewWidth: Float, viewHeight: Float, frame: PipFrame, lid: Float, walk: PipWalk?) {
        val fit = minOf(viewWidth / height, viewHeight / height)
        val saved = canvas.save()
        val jump = if (walk?.stopped != false) frame.lift.coerceAtLeast(0f) else 0f
        canvas.translate(viewWidth * .5f, viewHeight)
        canvas.scale(fit, fit)
        canvas.translate(-root.f(0), -root.f(1) - jump * height)
        val seat = frame.seat
        val crouch = frame.crouch
        val hipDrop = seat * seatHip + crouch * crouchHip
        val upperDrop = seat * seatChest + crouch * crouchChest
        if (tailJoint != null) {
            val joining = canvas.save()
            canvas.translate(0f, hipDrop * .64f)
            tailJoint.draw(canvas, paint)
            canvas.restoreToCount(joining)
        }
        for (i in legs.indices) {
            val foot = feet[i]
            val dx = ((walk?.x(i) ?: foot.x) - foot.x) * height
            val dy = ((walk?.y(i) ?: foot.y) - foot.y) * height
            val air = ((walk?.lift(i) ?: 0f) + jump * .16f) * height
            val roll = (walk?.flex(i) ?: 0f) * .23f * if (walk != null && walk.look < 0f) -1f else 1f
            // Hips flex over anchored soles. The knee splays without moving the contact point.
            val knee = if (foot.x < 0f) -1f else 1f
            val tuck = if (fourPaws) .012f else .026f
            legs[i].pose(dx, dy, air, roll, seat, crouch, tuck * knee * height)
            legs[i].skin.draw(canvas, paint)
        }
        val close = lid.coerceIn(0f, 1f)
        val travel = walk?.engaged ?: 0f
        val yaw = walk?.look ?: 0f
        val bob = (walk?.bob ?: 0f) + minOf(0f, frame.lift) * -.7f
        val lean = frame.tilt * DEG + yaw * travel * .048f + backward * seat * (if (fourPaws) .014f else .058f)
        val bodyX = (frame.shift * .68f + (walk?.sway ?: 0f)) * height
        val headX = (frame.headX * width / height + yaw * travel * .019f) * height
        val headY = frame.headY * height
        val blink = close * .922f
        val eyeX = frame.gazeX * width * .010f * (1f - close)
        val eyeY = frame.gazeY * height * .005f * (1f - close)
        val wingY = (frame.wing - (walk?.bob ?: 0f) * 11f) * height * .040f
        val tailY = (frame.tail + (walk?.sway ?: 0f) * 24f - travel * .82f) * height * .043f
        val tailX = tailY * .35f * if (tail.f(2) > tail.f(0)) 1f else -1f
        val pivotX = root.f(0)
        for (i in 0 until BODY_VERTICES) {
            val x = body.base[2 * i]
            val y = body.base[2 * i + 1]
            val weight = bodyWeights[i]
            body.vertices[2 * i] = x + weight * (bodyX + lean * (hipY - y) + (x - pivotX) * frame.stretch * .53f) +
                headWeights[i] * headX + gaze[i] * eyeX + tailWeights[i] * tailX
            val row = i / (COLS + 1)
            val settled = seat * seatRows[row] + crouch * crouchRows[row]
            body.vertices[2 * i + 1] = y + settled + weight * (height * bob - (hipY - y) * frame.stretch + (x - pivotX) * lean * .32f) +
                headWeights[i] * headY + eyelids[i] * blink + gaze[i] * eyeY - wingWeights[i] * wingY + tailWeights[i] * tailY
        }
        body.draw(canvas, paint)
        if (frame.yawn > .035f) {
            val mx = mouth.f(0)
            val my = mouth.f(1)
            val x = mx + bodyX + headX + lean * (hipY - my)
            val y = my + sag(my, hipDrop, upperDrop) + height * bob - (hipY - my) * frame.stretch + headY + 2f
            val rx = mouth.f(2) * (.61f + .39f * frame.yawn)
            val ry = mouth.f(3) * (.15f + 1.13f * frame.yawn)
            mouthPaint.alpha = (248 * frame.yawn).toInt()
            tongue.alpha = (212 * frame.yawn).toInt()
            canvas.drawOval(x - rx, y - ry, x + rx, y + ry, mouthPaint)
            canvas.drawOval(x - rx * .48f, y + ry * .28f, x + rx * .48f, y + ry * .83f, tongue)
        }
        canvas.restoreToCount(saved)
    }

    private fun sag(y: Float, hipDrop: Float, upperDrop: Float): Float = if (upperDrop == 0f) 0f else if (y < hipY) {
        hipDrop + (upperDrop - hipDrop) * (1f - smooth((y - neckY) / (hipY - neckY)))
    } else {
        hipDrop * (1f - smooth((y - hipY) / (floorY - hipY)))
    }

    private class Skin(val texture: Bitmap, val cols: Int, val rows: Int, left: Int = 0, top: Int = 0) {
        val base = FloatArray((cols + 1) * (rows + 1) * 2)
        val vertices = FloatArray(base.size)

        init {
            for (i in 0 until base.size / 2) {
                base[2 * i] = left + texture.width.toFloat() * (i % (cols + 1)) / cols
                base[2 * i + 1] = top + texture.height.toFloat() * (i / (cols + 1)) / rows
            }
        }

        fun draw(canvas: Canvas, paint: Paint) = canvas.drawBitmapMesh(texture, cols, rows, vertices, 0, null, 0, paint)
    }

    private class JointTexture(atlas: Bitmap, art: JSONObject) {
        private val origin = art.getJSONArray("origin")
        private val left = origin.f(0)
        private val top = origin.f(1)
        private val bitmap = art.getJSONArray("rect").let {
            Bitmap.createBitmap(atlas, it.getInt(0), it.getInt(1), it.getInt(2), it.getInt(3))
                .apply { density = Bitmap.DENSITY_NONE }
        }

        fun draw(canvas: Canvas, paint: Paint) = canvas.drawBitmap(bitmap, left, top, paint)
    }

    private class Leg(atlas: Bitmap, art: JSONObject) {
        private val rect = art.getJSONArray("rect")
        private val origin = art.getJSONArray("origin")
        val skin = Skin(Bitmap.createBitmap(atlas, rect.getInt(0), rect.getInt(1), rect.getInt(2), rect.getInt(3)),
            LEG_COLS, LEG_ROWS, origin.getInt(0), origin.getInt(1))
        private val sole = art.getJSONArray("sole")
        val soleX = sole.f(0)
        val soleY = sole.f(1)
        val joint = art.getDouble("joint").toFloat()
        private val pivot = joint - 15f
        private val ankle = soleY - (soleY - pivot) * .16f

        val supportLength = ankle - pivot

        private val seatedRows = FloatArray(LEG_ROWS + 1)
        private val crouchedRows = FloatArray(LEG_ROWS + 1)
        private val kneeRows = FloatArray(LEG_ROWS + 1)

        fun weldRest(seat: (Float) -> Float, crouch: (Float) -> Float) {
            // Follow the torso through the overlap band. Flex only the exposed ankle, so the
            // two textures cannot slide away from each other across a visible hip edge.
            val seam = minOf(joint + 4f, ankle - supportLength * .59f)
            val seatAtSeam = seat(seam)
            val crouchAtSeam = crouch(seam)
            for (row in 0..LEG_ROWS) {
                val y = skin.base[row * (LEG_COLS + 1) * 2 + 1]
                val t = ((y - seam) / (ankle - seam)).coerceIn(0f, 1f)
                seatedRows[row] = if (y <= seam) seat(y) else seatAtSeam * (1f - t)
                crouchedRows[row] = if (y <= seam) crouch(y) else crouchAtSeam * (1f - t)
                kneeRows[row] = 4f * t * (1f - t)
            }
        }

        fun pose(dx: Float, planeY: Float, air: Float, roll: Float, seat: Float, crouch: Float, kneeSplay: Float) {
            val flex = roll * (1f - .6f * smooth(((air - planeY) / (ankle - pivot) - .36f) / .42f))
            val c = cos(flex)
            val s = sin(flex)
            // Move the knee less than the sole and bend it on lift. The ankle/toes rotate as a
            // short unit; the fixed overlap at the hip prevents a seam from opening on extension.
            val kneeX = dx * .26f + air * .14f * if (dx < 0f) -1f else 1f
            for (i in 0 until skin.base.size / 2) {
                val x = skin.base[2 * i]
                val y = skin.base[2 * i + 1]
                val q = ((y - pivot) / (ankle - pivot)).coerceIn(0f, 1f)
                // Ease only near the ends. A full smoothstep shortens the middle of an
                // elevated shin enough to fold some of the short far legs inside out.
                val reach = skinReach(q)
                val bend = 4f * q * (1f - q)
                val toe = smooth((y - ankle + 20f) / 27f)
                val rx = x - soleX
                val ry = y - soleY
                val row = i / (LEG_COLS + 1)
                val restDrop = seat * seatedRows[row] + crouch * crouchedRows[row]
                skin.vertices[2 * i] = x + kneeX * bend + seat * kneeSplay * kneeRows[row] + dx * reach + (rx * c - ry * s - rx) * toe
                skin.vertices[2 * i + 1] = y + restDrop + (planeY - air) * reach + (rx * s + ry * c - ry) * toe
            }
        }
        private fun skinReach(t: Float): Float = when {
            t < .12f -> t * t / .2112f
            t > .88f -> 1f - (1f - t) * (1f - t) / .2112f
            else -> (t - .06f) / .88f
        }
    }

    companion object {
        private const val COLS = 24
        private const val ROWS = 32
        private const val LEG_COLS = 6
        private const val LEG_ROWS = 9
        private const val DEG = .017453292f
        private const val BODY_VERTICES = (COLS + 1) * (ROWS + 1)
        // Report the maximum (quadruped) storage; the biped uses two smaller meshes.
        const val VERTICES = BODY_VERTICES + 4 * (LEG_COLS + 1) * (LEG_ROWS + 1)
        const val GRID_BYTES = (BODY_VERTICES * (2 + 2 + 6) + (VERTICES - BODY_VERTICES) * 4 + (ROWS + 1) * 2 + 4 * (LEG_ROWS + 1) * 3) * 4

        fun loadPreview(assets: AssetManager): PipRig {
            val spec = assets.open("pet/pip-care/gait.json").bufferedReader().use { JSONObject(it.readText()) }
            val bitmap = assets.open("pet/pip-care/gait.webp").use { checkNotNull(BitmapFactory.decodeStream(it)) }
            return try { PipRig(bitmap, spec) } finally { bitmap.recycle() }
        }

        fun load(assets: AssetManager, stage: PetStage): PipRig {
            val key = stage.name.lowercase(Locale.ROOT)
            val spec = assets.open("pip/rig.json").bufferedReader().use { JSONObject(it.readText()).getJSONObject(key) }
            val bitmap = assets.open("pip/$key.webp").use { checkNotNull(BitmapFactory.decodeStream(it)) }
            return try { PipRig(bitmap, spec) } finally { bitmap.recycle() }
        }

        private fun JSONArray.f(i: Int): Float = getDouble(i).toFloat()
        private fun smooth(value: Float): Float = PipMotion.smooth(value)
    }
}
