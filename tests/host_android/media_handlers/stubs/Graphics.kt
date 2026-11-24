package android.graphics
class Bitmap { val width=1; val height=1; enum class CompressFormat { PNG }; fun compress(format:CompressFormat, quality:Int, output:java.io.OutputStream):Boolean = false; fun recycle() {} }
object BitmapFactory {
    class Options { var inJustDecodeBounds=false; var inSampleSize=1; var outWidth=0; var outHeight=0 }
    fun decodeByteArray(bytes: ByteArray, offset: Int, length: Int, options: Options? = null): Bitmap? = null
    fun decodeFile(path:String, options: Options? = null):Bitmap? = null
}
