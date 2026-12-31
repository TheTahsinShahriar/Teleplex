package dev.teleplex.app.ui.stream

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The picture at the top of Home with its blur and shadows already in it. Working those out for
 * every frame made a TV drop to a dozen frames a second; this way it only has to show an image.
 */
internal object Backdrop {
    private const val WIDTH = 1280
    private const val HEIGHT = 573
    /** Small enough that a tiny blur here is a wide one on screen. */
    private const val SMALL = 160

    private val made = LruCache<String, ImageBitmap>(5)

    suspend fun of(file: File): ImageBitmap? = made("${file.path} ${file.lastModified()}") {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        var sample = 1
        while (size.outWidth / (sample * 2) >= WIDTH) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    suspend fun of(name: String, bytes: ByteArray): ImageBitmap? = made(name) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }

    private suspend fun made(key: String, load: () -> Bitmap?): ImageBitmap? {
        made[key]?.let { return it }
        val image = withContext(Dispatchers.Default) { load()?.let(::bake)?.apply { prepareToDraw() }?.asImageBitmap() } ?: return null
        made.put(key, image)
        return image
    }

    private fun bake(picture: Bitmap): Bitmap {
        val out = createBitmap(WIDTH, HEIGHT)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        // Fills the frame from the middle of the picture, nearer its top, where the faces are.
        val scale = maxOf(WIDTH.toFloat() / picture.width, HEIGHT.toFloat() / picture.height)
        val wide = (WIDTH / scale).toInt()
        val tall = (HEIGHT / scale).toInt()
        val top = ((picture.height - tall) * 0.12f).toInt()
        val from = Rect((picture.width - wide) / 2, top, (picture.width + wide) / 2, top + tall)
        val all = Rect(0, 0, WIDTH, HEIGHT)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(picture, from, all, smooth)
        down(canvas, floatArrayOf(0.45f, 1f), intArrayOf(Color.TRANSPARENT, Color.BLACK), null)
        // The lower part goes out of focus before it goes dark.
        val layer = canvas.saveLayer(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), null)
        val soft = createBitmap(SMALL, SMALL * HEIGHT / WIDTH)
        val middle = picture.scale(maxOf(1, picture.width / 4), maxOf(1, picture.height / 4))
        val part = Rect(from.left / 4, from.top / 4, maxOf(1, from.right / 4), maxOf(1, from.bottom / 4))
        Canvas(soft).drawBitmap(middle, part, Rect(0, 0, soft.width, soft.height), smooth)
        blur(soft)
        canvas.drawBitmap(soft, null, all, smooth)
        down(canvas, floatArrayOf(0.35f, 0.62f, 1f), intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.TRANSPARENT), PorterDuffXfermode(PorterDuff.Mode.DST_IN))
        canvas.restoreToCount(layer)
        // Keeps the logo on the left and the name on the right readable over any picture.
        val sides = Paint().apply {
            shader = LinearGradient(
                0f, 0f, WIDTH.toFloat(), 0f, intArrayOf(0xCC000000.toInt(), Color.TRANSPARENT, Color.TRANSPARENT, 0xE0000000.toInt()),
                floatArrayOf(0f, 0.24f, 0.45f, 1f), Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(all, sides)
        return out
    }

    private fun down(canvas: Canvas, stops: FloatArray, colors: IntArray, mode: PorterDuffXfermode?) {
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, HEIGHT.toFloat(), colors, stops, Shader.TileMode.CLAMP)
            xfermode = mode
            isDither = true
        }
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
    }

    /** Averages each pixel with its neighbours, sideways and then down, twice. */
    private fun blur(bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        var from = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
        var to = IntArray(w * h)
        repeat(4) { pass ->
            val across = pass % 2 == 0
            for (y in 0 until h) for (x in 0 until w) {
                var r = 0
                var g = 0
                var b = 0
                for (d in -2..2) {
                    val color = if (across) from[y * w + (x + d).coerceIn(0, w - 1)] else from[(y + d).coerceIn(0, h - 1) * w + x]
                    r += color shr 16 and 255
                    g += color shr 8 and 255
                    b += color and 255
                }
                to[y * w + x] = Color.rgb(r / 5, g / 5, b / 5)
            }
            from = to.also { to = from }
        }
        bitmap.setPixels(from, 0, w, 0, 0, w, h)
    }
}
