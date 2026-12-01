package io.github.nanomuse.isolated

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import java.io.ByteArrayOutputStream
import java.io.File

/** These files contain only fixed case names and screens from a disposable guest. */
internal class ReferenceEmulatorEvidence(context: Context, phaseFile: String = "screen-steps.log") {
    private val dir = File(context.cacheDir, "tama-reference-evidence").apply { check(isDirectory || mkdirs()) }
    private val phases = dir.resolve(phaseFile)

    fun <T> step(name: String, block: () -> T): T {
        phases.appendText("$name START\n")
        return try {
            block().also { phases.appendText("$name PASS\n") }
        } catch (failure: Throwable) {
            phases.appendText("$name FAIL\n")
            throw failure
        }
    }

    fun observe(name: String) {
        require(name.matches(Regex("[A-Z0-9_]{2,40}")))
        phases.appendText("$name OBSERVED\n")
    }

    fun capture(name: String, image: Bitmap) {
        try {
            dir.resolve("$name.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            image.recycle()
        }
    }

    fun screen(rule: ComposeTestRule, name: String) = capture(name, rule.onRoot().captureToImage().asAndroidBitmap())

    companion object {
        val blueShirt = Color.rgb(35, 82, 201)
        val redShirt = Color.rgb(187, 46, 66)

        // Synthetic pixels with a controlled shirt or setting change. No photo of a real person.
        fun portrait(shirt: Int, wall: Int = Color.rgb(222, 230, 220)): ByteArray {
            val bitmap = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                fun rect(x1: Float, y1: Float, x2: Float, y2: Float, rgb: Int) {
                    paint.color = rgb
                    canvas.drawRect(x1, y1, x2, y2, paint)
                }
                fun oval(x1: Float, y1: Float, x2: Float, y2: Float, rgb: Int) {
                    paint.color = rgb
                    canvas.drawOval(x1, y1, x2, y2, paint)
                }
                val hair = Color.rgb(47, 35, 49)
                val skin = Color.rgb(198, 131, 93)
                canvas.drawColor(wall)
                rect(12f, 12f, 82f, 86f, Color.rgb(81, 109, 124))
                rect(18f, 18f, 76f, 80f, Color.rgb(175, 220, 230))
                rect(44f, 18f, 50f, 80f, Color.rgb(81, 109, 124))
                rect(18f, 46f, 76f, 52f, Color.rgb(81, 109, 124))
                rect(0f, 121f, 240f, 160f, Color.rgb(198, 186, 155))
                oval(181f, 66f, 215f, 110f, Color.rgb(75, 133, 94))
                rect(184f, 101f, 212f, 136f, Color.rgb(158, 89, 57))
                oval(84f, 94f, 168f, 202f, shirt)
                rect(97f, 121f, 154f, 160f, shirt)
                rect(116f, 84f, 138f, 107f, skin)
                oval(100f, 24f, 154f, 79f, hair)
                oval(104f, 37f, 150f, 94f, skin)
                oval(103f, 31f, 145f, 48f, hair)
                oval(113f, 59f, 119f, 65f, hair)
                oval(135f, 59f, 141f, 65f, hair)
                rect(122f, 77f, 133f, 79f, hair)
                return ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
            } finally {
                bitmap.recycle()
            }
        }

        fun visibleColor(bitmap: Bitmap, argb: Int): Boolean {
            var samples = 0
            for (y in 0 until bitmap.height step 3) for (x in 0 until bitmap.width step 3) {
                if (bitmap.getPixel(x, y) == argb && ++samples >= 35) return true
            }
            return false
        }
    }
}
