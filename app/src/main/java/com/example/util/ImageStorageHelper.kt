package com.example.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import androidx.activity.result.contract.ActivityResultContract
import com.example.R
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Opens Android's System File Manager (Storage Access Framework) filtered to images,
 * allowing users to browse folders (Downloads, Pictures, Internal Storage, Drive, etc.)
 * and pick image files without requiring broad storage permissions.
 */
class OpenImageFileManagerContract : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*"))
            putExtra("android.content.extra.SHOW_ADVANCED", true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        return if (resultCode == Activity.RESULT_OK) intent?.data else null
    }
}

object ImageStorageHelper {
    const val MEDIA_SCHEME = "desa-media"
    const val DEFAULT_MAX_DIMENSION = 1080
    const val DEFAULT_MAX_BYTES = 420_000

    private val httpClient by lazy { OkHttpClient() }

    /**
     * Compresses and saves a picked image URI into app-internal storage as a properly oriented JPEG
     * so previews load instantly and files stay compact for cloud upload via Firestore shared_media.
     */
    suspend fun savePickedImageToInternalStorage(
        context: Context,
        sourceUri: Uri,
        maxDimension: Int = DEFAULT_MAX_DIMENSION,
        maxBytes: Int = DEFAULT_MAX_BYTES
    ): String = withContext(Dispatchers.IO) {
        try {
            try {
                context.contentResolver.takePersistableUriPermission(
                    sourceUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                // Photo Picker or non-persistable providers don't support persistable grants
            }

            val rawBytes = context.contentResolver.openInputStream(sourceUri)?.use { it.readBytes() }
                ?: return@withContext sourceUri.toString()

            val compressedBytes = compressImageBytes(
                rawBytes = rawBytes,
                maxDimension = maxDimension,
                maxBytes = maxBytes
            ) ?: rawBytes

            val imagesDir = File(context.filesDir, "forum_images")
            if (!imagesDir.exists()) {
                imagesDir.mkdirs()
            }
            val destFile = File(imagesDir, "img_${UUID.randomUUID()}.jpg")
            FileOutputStream(destFile).use { output ->
                output.write(compressedBytes)
                output.flush()
            }
            if (destFile.exists() && destFile.length() > 0L) {
                Uri.fromFile(destFile).toString()
            } else {
                sourceUri.toString()
            }
        } catch (_: Exception) {
            sourceUri.toString()
        }
    }

    fun readCompressedBytes(
        context: Context?,
        rawUri: String,
        maxDimension: Int = DEFAULT_MAX_DIMENSION,
        maxBytes: Int = DEFAULT_MAX_BYTES
    ): ByteArray? {
        val parsed = runCatching { Uri.parse(rawUri) }.getOrNull() ?: return null
        val rawBytes = when (parsed.scheme?.lowercase()) {
            "file", null -> {
                val path = parsed.path ?: rawUri
                val file = File(path)
                if (file.exists() && file.canRead()) file.readBytes() else null
            }
            "content" -> {
                context?.contentResolver?.openInputStream(parsed)?.use { it.readBytes() }
            }
            else -> null
        } ?: return null

        return compressImageBytes(
            rawBytes = rawBytes,
            maxDimension = maxDimension,
            maxBytes = maxBytes
        ) ?: if (rawBytes.size <= maxBytes) rawBytes else null
    }

    fun cacheMediaBytes(context: Context, mediaId: String, bytes: ByteArray): File {
        val cacheDir = File(context.cacheDir, "desa_media")
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val safeId = mediaId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val cacheFile = File(cacheDir, "$safeId.jpg")
        FileOutputStream(cacheFile).use { out ->
            out.write(bytes)
            out.flush()
        }
        return cacheFile
    }

    fun loadCachedMediaFile(context: Context, mediaId: String): File? {
        val safeId = mediaId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(File(context.cacheDir, "desa_media"), "$safeId.jpg")
        return if (file.exists() && file.length() > 0L) file else null
    }

    suspend fun resolveMediaBytes(context: Context, modelUrl: String): ByteArray? =
        withContext(Dispatchers.IO) {
            val trimmed = modelUrl.trim()
            if (trimmed.isEmpty()) return@withContext null
            val uri = Uri.parse(trimmed)
            when (uri.scheme?.lowercase()) {
                MEDIA_SCHEME -> {
                    val mediaId = (uri.host ?: uri.path?.trimStart('/')).orEmpty()
                    if (mediaId.isBlank()) return@withContext null
                    loadCachedMediaFile(context, mediaId)?.let { return@withContext it.readBytes() }
                    val db = FirebaseFirestore.getInstance(context.getString(R.string.firestore_database_id))
                    val snap = db.collection("shared_media").document(mediaId).get().await()
                    val b64 = snap.getString("dataBase64").orEmpty()
                    if (b64.isBlank()) return@withContext null
                    val decoded = Base64.decode(b64, Base64.DEFAULT)
                    if (decoded.isNotEmpty()) {
                        cacheMediaBytes(context, mediaId, decoded)
                    }
                    decoded
                }
                "file" -> uri.path?.let { File(it).takeIf { f -> f.exists() }?.readBytes() }
                "content" -> context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                "http", "https" -> {
                    val req = Request.Builder().url(trimmed).build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) resp.body?.bytes() else null
                    }
                }
                else -> null
            }
        }

    suspend fun exportImageToStream(
        context: Context,
        modelUrl: String,
        outputStream: OutputStream
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = resolveMediaBytes(context, modelUrl)
                ?: throw IllegalStateException("Gambar tidak ditemukan atau belum selesai dimuat.")
            outputStream.write(bytes)
            outputStream.flush()
        }
    }

    fun compressImageBytes(
        rawBytes: ByteArray,
        maxDimension: Int,
        maxBytes: Int
    ): ByteArray? {
        if (rawBytes.isEmpty()) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var inSampleSize = 1
        var halfW = bounds.outWidth / 2
        var halfH = bounds.outHeight / 2
        while (halfW / inSampleSize >= maxDimension || halfH / inSampleSize >= maxDimension) {
            inSampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            this.inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts) ?: return null

        // Apply EXIF orientation if present
        val rotationDegrees = readExifRotation(rawBytes)
        if (rotationDegrees != 0f) {
            val matrix = Matrix().apply { postRotate(rotationDegrees) }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) {
                bitmap.recycle()
                bitmap = rotated
            }
        }

        // Scale down to fit maxDimension cleanly
        val largestSide = maxOf(bitmap.width, bitmap.height)
        if (largestSide > maxDimension) {
            val scale = maxDimension.toFloat() / largestSide.toFloat()
            val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
            if (scaled !== bitmap) {
                bitmap.recycle()
                bitmap = scaled
            }
        }

        val out = ByteArrayOutputStream()
        var currentBitmap = bitmap
        val qualities = intArrayOf(82, 70, 58, 45)
        for (attempt in 0..2) {
            for (q in qualities) {
                out.reset()
                currentBitmap.compress(Bitmap.CompressFormat.JPEG, q, out)
                if (out.size() <= maxBytes) {
                    val result = out.toByteArray()
                    currentBitmap.recycle()
                    return result
                }
            }
            // Downscale further if still exceeding maxBytes
            val nextW = (currentBitmap.width * 0.72f).toInt().coerceAtLeast(160)
            val nextH = (currentBitmap.height * 0.72f).toInt().coerceAtLeast(160)
            val smaller = Bitmap.createScaledBitmap(currentBitmap, nextW, nextH, true)
            if (smaller !== currentBitmap) {
                currentBitmap.recycle()
                currentBitmap = smaller
            }
        }
        out.reset()
        currentBitmap.compress(Bitmap.CompressFormat.JPEG, 40, out)
        val fallbackResult = out.toByteArray()
        currentBitmap.recycle()
        return fallbackResult
    }

    private fun readExifRotation(rawBytes: ByteArray): Float = try {
        val exif = ExifInterface(ByteArrayInputStream(rawBytes))
        when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    } catch (_: Exception) {
        0f
    }
}
