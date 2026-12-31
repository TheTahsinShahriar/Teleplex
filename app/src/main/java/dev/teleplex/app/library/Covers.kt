package dev.teleplex.app.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest

/** The person's own covers. Images are shrunk once and kept here, so links are only opened the first time. */
class Covers(private val dir: File) {

    fun file(name: String): File = File(dir, File(name).name)

    /** Whether a cover stands like a film poster. */
    fun portrait(name: String): Boolean {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file(name).path, size)
        return size.outHeight > size.outWidth
    }

    /** Downloads an image. Throws [IOException] with a message fit to show. */
    fun download(link: String): ByteArray {
        if (!link.startsWith("https://", ignoreCase = true)) throw IOException("Use a link that starts with https://")
        val connection = try {
            URL(link).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            throw IOException("That link isn't valid.")
        }
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        // Some image hosts turn away requests that name no client.
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Android TV)")
        try {
            if (connection.responseCode != 200) throw IOException("The site answered with error ${connection.responseCode}.")
            return connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16_384)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_BYTES) throw IOException("That image is over 12 MB.")
                }
                out.toByteArray()
            }
        } catch (e: UnknownHostException) {
            throw IOException("Couldn't reach that site.")
        } catch (e: SocketTimeoutException) {
            throw IOException("That site took too long to answer.")
        } catch (e: ConnectException) {
            throw IOException("Couldn't reach that site.")
        } finally {
            connection.disconnect()
        }
    }

    /** Shrinks and stores an image; returns its name. Throws [IOException] when it isn't one. */
    fun store(bytes: ByteArray, sharp: Boolean): String {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth <= 0 || size.outHeight <= 0) throw IOException("That isn't an image this TV can read.")
        val (short, long, quality) = if (sharp) Triple(1000, 1500, 90) else Triple(600, 900, 80)
        // A flat cover also fills the top of Home, across the whole screen.
        val flat = size.outWidth > size.outHeight
        val maxWidth = if (flat) long * 4 / 3 else short
        val maxHeight = if (flat) short * 4 / 3 else long
        // Decode near the final size, so a huge photo never sits in memory whole.
        var sample = 1
        while (size.outWidth / (sample * 2) >= maxWidth && size.outHeight / (sample * 2) >= maxHeight) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw IOException("That isn't an image this TV can read.")
        val scale = minOf(1f, maxWidth / decoded.width.toFloat(), maxHeight / decoded.height.toFloat())
        val scaled = Bitmap.createScaledBitmap(
            decoded, (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true,
        )
        return keep(ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray(), "jpg")
    }

    /** Stores a profile photo: the middle of the picture, square and small. */
    fun storePhoto(bytes: ByteArray): String {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth <= 0 || size.outHeight <= 0) throw IOException("That isn't an image this TV can read.")
        var sample = 1
        while (minOf(size.outWidth, size.outHeight) / (sample * 2) >= PHOTO) sample *= 2
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("That isn't an image this TV can read.")
        val side = minOf(picture.width, picture.height)
        val cut = Bitmap.createBitmap(picture, (picture.width - side) / 2, (picture.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(cut, minOf(side, PHOTO), minOf(side, PHOTO), true)
        return keep(ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray(), "jpg")
    }

    /** Stores a show's name drawn on a see-through ground, without the empty space around it. */
    fun storeLogo(bytes: ByteArray): String {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth <= 0 || size.outHeight <= 0) throw IOException("That isn't an image this TV can read.")
        var sample = 1
        while (maxOf(size.outWidth, size.outHeight) / (sample * 2) >= 1200) sample *= 2
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("That isn't an image this TV can read.")
        val w = picture.width
        val h = picture.height
        val pixels = IntArray(w * h).also { picture.getPixels(it, 0, w, 0, 0, w, h) }
        var left = w
        var top = h
        var right = -1
        var bottom = -1
        for (y in 0 until h) for (x in 0 until w) if (pixels[y * w + x] ushr 24 > 40) {
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = y
        }
        if (right < 0) throw IOException("That logo is empty.")
        if (pixels.none { it ushr 24 < 40 }) throw IOException("A logo needs a see-through background, like a PNG has.")
        val cut = Bitmap.createBitmap(picture, left, top, right - left + 1, bottom - top + 1)
        val scale = minOf(1f, 640f / cut.width, 320f / cut.height)
        val scaled = Bitmap.createScaledBitmap(cut, (cut.width * scale).toInt().coerceAtLeast(1), (cut.height * scale).toInt().coerceAtLeast(1), true)
        return keep(ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(), "png")
    }

    private fun keep(image: ByteArray, type: String): String {
        // Named by content: a new cover gets a new name, so no image cache shows the old one.
        val name = MessageDigest.getInstance("SHA-1").digest(image).joinToString("") { "%02x".format(it) } + ".$type"
        dir.mkdirs()
        file(name).writeBytes(image)
        return name
    }

    /** Deletes covers nothing uses any more. */
    fun keepOnly(names: Set<String>) {
        dir.listFiles()?.filter { it.name !in names }?.forEach { it.delete() }
    }

    private companion object {
        const val MAX_BYTES = 12 shl 20
        const val PHOTO = 400
    }
}
