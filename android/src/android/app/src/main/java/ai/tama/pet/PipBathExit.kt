// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.pet

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import androidx.annotation.RequiresApi
import androidx.compose.runtime.staticCompositionLocalOf
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

// Offsets from build-pip-care-motion.py: frame 50 is the final tub hold. The bytes of the
// approved animated WebP are unchanged. Only the in-memory RIFF length of this prefix differs.
internal object PipBathExit {
    private const val BODY_BYTES = 2_155_336
    const val BODY_MS = 5_315L
    const val POSES = 7
    const val HOLD_MS = 150L
    private const val SIZE = 320

    @RequiresApi(28)
    fun source(asset: PetAnimatedAsset): ImageDecoder.Source {
        check(asset.file == "pet/pip-care/bath.webp")
        val prefix = ByteArray(BODY_BYTES)
        DataInputStream(asset.assets.open(asset.file)).use { it.readFully(prefix) }
        val buffer = ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(4, prefix.size - 8)
        return ImageDecoder.createSource(buffer)
    }

    fun poses(asset: PetAnimatedAsset): List<Bitmap> {
        val atlas = asset.assets.open("pet/pip-care/bath-exit.webp").use {
            BitmapFactory.decodeStream(it)
        }?.takeIf { it.width == 3 * SIZE && it.height == 3 * SIZE }
            ?: throw IllegalArgumentException("Invalid Pip bath exit atlas")
        return try {
            List(POSES) { i -> Bitmap.createBitmap(atlas, (i % 3) * SIZE, (i / 3) * SIZE, SIZE, SIZE) }
        } finally { atlas.recycle() }
    }
}

internal enum class PipBathEvent { DECODED, NATIVE_END, NATIVE_TIMEOUT, EXIT_FRAME, EXIT_TIMEOUT, FINISHED }

// The isolated guest supplies a sink; normal rendering has no subscriber or per-frame logging.
internal val LocalPipBathProbe = staticCompositionLocalOf<((PipBathEvent, Int) -> Unit)?> { null }
