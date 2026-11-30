package ai.tama.pet

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

// Keep stance arithmetic running in small chunks even on a renderer that misses frames.
// Bound the work from a single late tick (e.g. after the app was suspended).
internal inline fun advancePipVisit(elapsedMs: Long, tick: (Long) -> Unit) {
    var remaining = elapsedMs.coerceIn(1L, 240L)
    while (remaining > 0L) {
        val dt = minOf(remaining, 32L)
        tick(dt)
        remaining -= dt
    }
}

/** Sole offsets from the pelvis's floor anchor, in neutral body heights. Back limbs draw first. */
internal data class PipFoot(val x: Float, val y: Float)

/** Actual projected distances, not normalized room coordinates (rooms have different aspect ratios). */
internal data class PipProjection(val width: Float, val height: Float, val body: Float)

internal class PipPlant {
    var x = 0f // fixed projected landing coordinate while planted
    var y = 0f
    var air = 0f // body heights above the plantar contact, independent of perspective
    var flex = 0f
    var active = false
    var fromX = 0f
    var fromY = 0f
    var toX = 0f
    var toY = 0f
}

/**
 * A small 2.5D pose solver. Inputs are the same projected root and scale used to draw Pip. Each
 * stance stores a world-space sole, so inverse projection compensates for both room travel and
 * perspective. Swing follows a smooth arc to a new sole; it never pushes a planted foot along.
 * A destination/interruption only changes future swings. An airborne foot finishes its arc first.
 */
internal class PipWalk(private val feet: List<PipFoot>) {
    val plants = Array(feet.size) { PipPlant() }
    private val diagonal = if (feet.size == 4) intArrayOf(0b1010, 0b0101) else intArrayOf(0b10, 0b01)
    private var group = 0
    private var phaseMs = 0L
    private var spanMs = 1L
    private var clearance = 0f
    private var groupActive = false
    private var projected: PipProjection? = null
    private var room: HabitatFloor? = null
    private var travelId = 0
    private var first = true
    private var worldX = 0f
    private var worldY = 0f
    private var body = 1f
    private var speed = 0f
    var sway = 0f
        private set
    var bob = 0f
        private set
    var look = 0f
        private set
    var engaged = 0f
        private set
    val stopped: Boolean get() = !groupActive && engaged < .03f

    fun reset() {
        projected = null
        groupActive = false
        group = 0
        first = true
        travelId = 0
        sway = 0f
        bob = 0f
        look = 0f
        engaged = 0f
        speed = 0f
    }

    fun x(i: Int): Float = if (projected == null) feet[i].x else (plants[i].x - worldX) / body
    fun y(i: Int): Float = if (projected == null) feet[i].y else (plants[i].y - worldY) / body
    fun lift(i: Int): Float = if (projected == null) 0f else plants[i].air
    fun flex(i: Int): Float = if (projected == null) 0f else plants[i].flex

    fun step(ms: Long, view: PipProjection, floor: HabitatFloor, location: HabitatBlocking) {
        val rootX = location.x * view.width
        val rootY = location.y * view.height
        val height = (view.body * location.scale).coerceAtLeast(1f)
        if (view != projected || room != floor) {
            reset()
            projected = view
            room = floor
            for (i in plants.indices) {
                plants[i].apply {
                    x = rootX + feet[i].x * height
                    y = rootY + feet[i].y * height
                    air = 0f
                    flex = 0f
                    active = false
                }
            }
            worldX = rootX
            worldY = rootY
        }
        val dt = ms.coerceIn(1L, 80L)
        val ease = PipMotion.smooth(dt / 150f).coerceAtLeast(dt / 320f)
        val instantSpeed = hypot(rootX - worldX, rootY - worldY) / dt
        speed += (instantSpeed - speed) * (dt / 95f).coerceAtMost(1f)
        worldX = rootX
        worldY = rootY
        body = height
        val traveling = location.beat == HabitatBeat.TRAVEL
        val leftX = location.destinationX * view.width - rootX
        val leftY = location.destinationY * view.height - rootY
        val left = hypot(leftX, leftY)
        val walking = traveling && left > .009f * height
        val dx = if (walking) leftX / left else 0f
        val dy = if (walking) leftY / left else 0f
        if (travelId != location.travelId) {
            travelId = location.travelId
            first = true
        }
        engaged += ((if (walking) 1f else 0f) - engaged) * ease
        look += ((if (walking) dx else 0f) - look) * ease

        if (groupActive) updateSwing(dt)
        if (!groupActive) {
            if (walking) {
                val mask = diagonal[group]
                var trailing = -Float.MAX_VALUE
                for (i in plants.indices) if (mask and (1 shl i) != 0) {
                    trailing = maxOf(trailing, ((worldX + feet[i].x * body - plants[i].x) * dx +
                        (worldY + feet[i].y * body - plants[i].y) * dy) / body)
                }
                if (first || trailing >= .040f) {
                    // Aim just ahead of the predicted body at landing, never beyond the route's
                    // endpoint. Fast travel increases cadence, not sliding or sweeping toes.
                    val beat = (226f - 92f * (speed / body * 1000f - .24f)).toLong().coerceIn(150L, 227L)
                    val dist = minOf(left, height * .134f, speed * beat * .90f + height * .060f)
                    startSwing(mask, rootX + dx * dist, rootY + dy * dist, beat, .062f)
                    group = (group + 1) % diagonal.size
                    first = false
                }
            } else {
                // Close the stance with small, one-foot recovery steps after arrival or touch.
                var index = -1
                var largest = .008f * body
                for (i in plants.indices) {
                    val p = plants[i]
                    val drift = hypot(worldX + feet[i].x * body - p.x, worldY + feet[i].y * body - p.y)
                    if (drift > largest) {
                        largest = drift
                        index = i
                    }
                }
                if (index >= 0) startSwing(1 shl index, rootX, rootY, 158L, .028f)
            }
        }
        var strength = 0f
        for (plant in plants) strength = maxOf(strength, plant.air)
        val swingSide = if (group == 0) -1f else 1f
        bob += ((strength * -.33f) - bob) * (dt / 68f).coerceAtMost(1f)
        sway += (strength * swingSide * .25f - sway) * (dt / 94f).coerceAtMost(1f)
    }

    private fun startSwing(mask: Int, targetX: Float, targetY: Float, span: Long, height: Float) {
        phaseMs = 0
        spanMs = span
        clearance = height
        groupActive = true
        for (i in plants.indices) {
            val p = plants[i]
            p.active = mask and (1 shl i) != 0
            if (!p.active) continue
            p.fromX = p.x
            p.fromY = p.y
            p.toX = targetX + feet[i].x * body
            p.toY = targetY + feet[i].y * body
        }
    }

    private fun updateSwing(dt: Long) {
        phaseMs = minOf(spanMs, phaseMs + dt)
        val t = phaseMs.toFloat() / spanMs
        val ease = PipMotion.smooth(t)
        val arc = sin(t * PI_F).coerceAtLeast(0f)
        val done = phaseMs == spanMs
        for (p in plants) if (p.active) {
            p.x = p.fromX + (p.toX - p.fromX) * ease
            p.y = p.fromY + (p.toY - p.fromY) * ease
            p.air = if (done) 0f else clearance * arc * arc
            // Toe leaves after the hip, then reaches flat again just before load transfer.
            p.flex = if (done) 0f else sin(t * PI_F * 2f) * arc
            p.active = !done
        }
        groupActive = !done
    }

    companion object { private const val PI_F = 3.1415927f }
}
