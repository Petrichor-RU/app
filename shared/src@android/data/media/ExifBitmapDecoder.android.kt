package nl.petrichor.app.data.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import io.github.ismoy.imagepickerkmp.extensions.loadBytes
import io.github.ismoy.imagepickerkmp.picker.PhotoResult
import nl.petrichor.app.platform.applicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Upper bound for a picked photo's decoded size; larger photos are downsampled. */
private const val MAX_IMAGE_DIMENSION = 2048

internal actual fun loadImagePainter(
    path: String,
    maxDimension: Int,
): Painter? = loadExifOrientedPainter(imageUriForLoading(path), maxDimension)

internal actual suspend fun loadPickedPhotoPainter(photo: PhotoResult): Painter? = loadExifOrientedPainter(photo.uri, MAX_IMAGE_DIMENSION)

private fun loadExifOrientedPainter(
    uri: String,
    maxDimension: Int,
): Painter? =
    readImageBytes(uri)?.let { bytes ->
        decodeExifOrientedBitmap(bytes, exifOrientationOfUri(uri, bytes), maxDimension)?.let { bitmap ->
            BitmapPainter(bitmap.asImageBitmap())
        }
    }

/**
 * Reads the EXIF orientation for [uri]. When [uri] is a local file we read the tag
 * from the file path (ExifInterface(String)), the same constructor the image
 * picker uses — the InputStream-based constructor misreads the tag on some
 * camera JPEGs, which made freshly taken photos render upside down. Falls back
 * to parsing [bytes] for content:// URIs.
 */
private fun exifOrientationOfUri(
    uri: String,
    bytes: ByteArray,
): Int {
    val file =
        when {
            uri.startsWith("file://") -> File(uri.toUri().path.orEmpty())
            uri.startsWith("content://") -> null
            else -> File(uri)
        }
    if (file != null && file.exists()) {
        return runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }
    return exifOrientationOf(bytes)
}

/**
 * Decodes [bytes] into a bitmap with the EXIF [orientation] applied. BitmapFactory
 * ignores the EXIF orientation tag, so portrait photos would otherwise render
 * rotated 90 degrees.
 */
private fun decodeExifOrientedBitmap(
    bytes: ByteArray,
    orientation: Int,
    maxDimension: Int,
): Bitmap? {
    val decoded = decodeDownsampled(bytes, maxDimension) ?: return null
    return applyExifTransform(decoded, orientation)
}

private fun decodeDownsampled(
    bytes: ByteArray,
    maxDimension: Int,
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options =
        BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(maxOf(bounds.outWidth, bounds.outHeight), maxDimension)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

private fun applyExifTransform(
    bitmap: Bitmap,
    orientation: Int,
): Bitmap {
    (val scaleX, val scaleY, val degrees) = exifTransform(orientation) ?: return bitmap
    val matrix =
        Matrix().apply {
            setScale(scaleX, scaleY)
            postRotate(degrees)
        }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

private fun readImageBytes(uri: String): ByteArray? =
    try {
        openImageStream(uri)?.use { it.readBytes() }
    } catch (_: IOException) {
        null
    }

private fun openImageStream(uri: String): InputStream? =
    when {
        // Read our own files directly: going through the content resolver for
        // file:// URIs can fail on some devices, which would drop us onto the
        // picker's re-encoding loadBytes() path that strips the EXIF tag.
        uri.startsWith("file://") -> {
            File(uri.toUri().path.orEmpty()).inputStream()
        }

        uri.startsWith("content://") -> {
            applicationContext().contentResolver.openInputStream(uri.toUri())
        }

        else -> {
            File(uri).inputStream()
        }
    }

/** Largest power-of-two subsampling that keeps the decoded longest side at or above [target]. */
private fun sampleSizeFor(
    sourceDimension: Int,
    target: Int,
): Int {
    var sampleSize = 1
    while (sourceDimension / (sampleSize * 2) >= target) {
        sampleSize *= 2
    }
    return sampleSize
}

/** Reads the picked photo's bytes, falling back to the picker's re-encoding loader. */
internal fun readPickedImageBytes(photo: PhotoResult): ByteArray = readImageBytes(photo.uri) ?: photo.loadBytes()
