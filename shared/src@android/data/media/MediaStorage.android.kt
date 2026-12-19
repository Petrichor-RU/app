package nl.petrichor.app.data.media

import io.github.ismoy.imagepickerkmp.picker.PhotoResult
import nl.petrichor.app.platform.applicationContext
import java.io.File

internal actual suspend fun saveMediaImage(
    photo: PhotoResult,
    extension: String,
    scope: MediaScope,
): String {
    val directory = File(applicationContext().filesDir, scope.directoryName).apply { mkdirs() }
    val sourceBytes = readPickedImageBytes(photo)
    check(sourceBytes.isNotEmpty()) { "Selected image contains no data." }
    // Store the picked bytes verbatim, keeping the EXIF orientation tag. The tag is
    // applied exactly once, at load time (see loadExifOrientedPainter); re-encoding
    // here would risk dropping the tag without rotating (or rotating twice), which
    // is what made freshly taken camera photos render upside down.
    val storedExtension =
        extension.lowercase().takeIf { it in setOf("jpg", "jpeg", "png", "webp", "heic") } ?: "jpg"
    val file = File(directory, "image_${System.currentTimeMillis()}.$storedExtension")
    file.writeBytes(sourceBytes)
    return file.absolutePath
}

internal actual suspend fun deleteStoredImage(path: String) {
    check(File(path).delete() || !File(path).exists()) {
        "Could not delete stored image."
    }
}

internal actual fun imageUriForLoading(path: String): String = path

// Caching lives in the shared loader (rememberStoredImagePainter), keyed on path and size.
internal actual val decodesAtRequestedSize: Boolean = true
