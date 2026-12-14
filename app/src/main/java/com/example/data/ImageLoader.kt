package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max

private const val MAX_IMAGE_DIMENSION_PX = 1280
private const val MAX_DOWNLOAD_BYTES = 15 * 1024 * 1024 // 15 MB
private const val NETWORK_TIMEOUT_MS = 12_000

private val SUPPORTED_MIME_TYPES = setOf("image/jpeg", "image/jpg", "image/png")
private val SUPPORTED_EXTENSIONS = setOf("jpg", "jpeg", "png")

data class LoadedImage(
    val bitmap: Bitmap,
    val displayName: String
)

sealed interface ImageLoadResult {
    data class Success(val image: LoadedImage) : ImageLoadResult
    data class Failure(val reason: String) : ImageLoadResult
}

object ImageLoader {

    suspend fun loadImageFromUri(context: Context, uri: Uri): ImageLoadResult =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val displayName = resolveDisplayName(context, uri)
            val mimeType = resolver.getType(uri)?.lowercase()

            if (!isSupportedFormat(mimeType, displayName)) {
                return@withContext ImageLoadResult.Failure(
                    "Unsupported file format. Please choose a JPG, JPEG, or PNG image."
                )
            }

            val bitmap = decodeScaledBitmap(context, uri)
                ?: return@withContext ImageLoadResult.Failure(
                    "Could not read the selected image. Please choose a valid JPG, JPEG, or PNG file."
                )

            ImageLoadResult.Success(
                LoadedImage(
                    bitmap = bitmap,
                    displayName = displayName ?: "Selected image"
                )
            )
        }

    suspend fun loadImageFromUrl(rawUrl: String): ImageLoadResult = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        val parsedUrl = try {
            URL(trimmed)
        } catch (_: Exception) {
            return@withContext ImageLoadResult.Failure(
                "Please enter a valid http:// or https:// image link."
            )
        }

        val protocol = parsedUrl.protocol.lowercase()
        if (protocol != "http" && protocol != "https") {
            return@withContext ImageLoadResult.Failure(
                "Only http:// and https:// image links are supported."
            )
        }

        var connection: HttpURLConnection? = null
        try {
            connection = (parsedUrl.openConnection() as HttpURLConnection).apply {
                connectTimeout = NETWORK_TIMEOUT_MS
                readTimeout = NETWORK_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "image/jpeg, image/png, image/*")
                setRequestProperty("User-Agent", "AnimalIdentifierAI/1.0")
            }

            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                return@withContext ImageLoadResult.Failure(
                    "Could not download image (HTTP $responseCode). Try a direct JPG or PNG link."
                )
            }

            val bytes = connection.inputStream.use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(chunk)
                    if (read == -1) break
                    total += read
                    if (total > MAX_DOWNLOAD_BYTES) {
                        return@withContext ImageLoadResult.Failure(
                            "Image is too large (over 15 MB). Please choose a smaller JPG or PNG."
                        )
                    }
                    buffer.write(chunk, 0, read)
                }
                buffer.toByteArray()
            }

            val decoded = decodeScaledBytes(bytes)
                ?: return@withContext ImageLoadResult.Failure(
                    "That link did not return a readable JPG or PNG image."
                )

            val fileName = parsedUrl.path
                .substringAfterLast('/')
                .substringBefore('?')
                .takeIf { it.isNotBlank() }
                ?: "Web image"

            ImageLoadResult.Success(
                LoadedImage(
                    bitmap = decoded,
                    displayName = fileName
                )
            )
        } catch (e: Exception) {
            ImageLoadResult.Failure(
                e.localizedMessage
                    ?: "Could not load an image from that link. Please check the URL and try again."
            )
        } finally {
            connection?.disconnect()
        }
    }

    fun createCameraPhotoUri(context: Context): Uri {
        val photosDir = File(context.cacheDir, "camera_photos").apply {
            if (!exists()) mkdirs()
        }
        val photoFile = File(photosDir, "animal_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            photoFile
        )
    }

    private fun isSupportedFormat(mimeType: String?, displayName: String?): Boolean {
        if (mimeType != null) {
            if (mimeType in SUPPORTED_MIME_TYPES) return true
            // Some content providers return application/octet-stream; fall back to extension check.
            if (mimeType != "application/octet-stream" && !mimeType.startsWith("image/")) {
                return false
            }
            if (mimeType.startsWith("image/") && mimeType !in SUPPORTED_MIME_TYPES) {
                // Allow extension fallback only if unknown, otherwise reject e.g. image/gif or image/svg+xml
                val ext = displayName?.substringAfterLast('.', "")?.lowercase()
                return ext in SUPPORTED_EXTENSIONS
            }
        }
        val extension = displayName?.substringAfterLast('.', "")?.lowercase()
        return extension.isNullOrEmpty() || extension in SUPPORTED_EXTENSIONS
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver

        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
        } ?: return null

        val rawWidth = boundsOptions.outWidth
        val rawHeight = boundsOptions.outHeight
        if (rawWidth <= 0 || rawHeight <= 0) return null

        var sampleSize = 1
        while (max(rawWidth / sampleSize, rawHeight / sampleSize) > MAX_IMAGE_DIMENSION_PX * 2) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: return null

        val oriented = applyExifOrientation(context, uri, decoded)
        return scaleDownIfNeeded(oriented)
    }

    private fun decodeScaledBytes(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOptions)
        val rawWidth = boundsOptions.outWidth
        val rawHeight = boundsOptions.outHeight
        if (rawWidth <= 0 || rawHeight <= 0) return null

        var sampleSize = 1
        while (max(rawWidth / sampleSize, rawHeight / sampleSize) > MAX_IMAGE_DIMENSION_PX * 2) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions) ?: return null
        return scaleDownIfNeeded(decoded)
    }

    private fun applyExifOrientation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                ExifInterface(inputStream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }

        return try {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated != bitmap) {
                bitmap.recycle()
            }
            rotated
        } catch (_: Exception) {
            bitmap
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap): Bitmap {
        val longestSide = max(bitmap.width, bitmap.height)
        if (longestSide <= MAX_IMAGE_DIMENSION_PX) return bitmap

        val scale = MAX_IMAGE_DIMENSION_PX.toFloat() / longestSide.toFloat()
        val targetWidth = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val targetHeight = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        if (scaled != bitmap) {
            bitmap.recycle()
        }
        return scaled
    }
}
