package ai.tama.pet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** Only the selected and resized background is copied to app-private, non-backed-up storage. */
internal object HabitatPreferences {
    private const val FILE = "tama_test_habitat"
    private const val MAX_PHOTO_EDGE = 1440

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private inline fun <reified T : Enum<T>> choice(raw: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == raw } ?: default

    fun read(context: Context): HabitatAppearance = prefs(context).let {
        HabitatAppearance(
            room = choice(it.getString("room", null), HabitatRoom.ATELIER),
            rug = choice(it.getString("rug", null), HabitatRug.ORIGINAL),
            monitor = choice(it.getString("monitor", null), HabitatMonitor.OCEAN),
            decoration = choice(it.getString("decoration", null), HabitatDecoration.NONE),
            look = choice(it.getString("look", null), HabitatLook.CURRENT),
        )
    }

    fun write(context: Context, appearance: HabitatAppearance) {
        prefs(context).edit()
            .putString("room", appearance.room.name)
            .putString("rug", appearance.rug.name)
            .putString("monitor", appearance.monitor.name)
            .putString("decoration", appearance.decoration.name)
            .putString("look", appearance.look.name)
            .apply()
    }

    fun photo(context: Context): File = File(context.noBackupFilesDir, "habitat/background.jpg")

    /** Called off the UI thread. A failed decode or write leaves the previous photo intact. */
    fun importPhoto(context: Context, uri: Uri): Boolean = runCatching {
        require(uri.scheme == "content")
        val bitmap = decode(context, uri) ?: throw IOException("No decodable photo")
        try {
            val destination = photo(context)
            destination.parentFile?.mkdirs()
            val atomic = AtomicFile(destination)
            val stream = atomic.startWrite()
            try {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 89, stream)) throw IOException("Photo encoding failed")
                atomic.finishWrite(stream)
            } catch (error: Exception) {
                atomic.failWrite(stream)
                throw error
            }
        } finally {
            bitmap.recycle()
        }
    }.isSuccess

    private fun decode(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val width = info.size.width
                val height = info.size.height
                val maxEdge = maxOf(width, height)
                if (maxEdge > MAX_PHOTO_EDGE) {
                    val scale = MAX_PHOTO_EDGE.toDouble() / maxEdge
                    decoder.setTargetSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_PHOTO_EDGE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }
}
