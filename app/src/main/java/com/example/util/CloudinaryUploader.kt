package com.example.util

import android.content.Context
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class CloudinaryConfigMissingException(
    message: String = "Konfigurasi Cloudinary belum diatur. Isi Cloud Name & Upload Preset terlebih dahulu."
) : IllegalStateException(message)

object CloudinaryUploader {

    private const val PREFS_NAME = "desa_cloudinary_runtime"
    private const val KEY_CLOUD_NAME = "cloud_name"
    private const val KEY_UPLOAD_PRESET = "upload_preset"

    private const val PLACEHOLDER_CLOUD_NAME = "CLOUDINARY_CLOUD_NAME_DEFAULT_VALUE"
    private const val PLACEHOLDER_UPLOAD_PRESET = "CLOUDINARY_UPLOAD_PRESET_DEFAULT_VALUE"

    @Volatile
    private var runtimeCloudName: String = ""

    @Volatile
    private var runtimeUploadPreset: String = ""

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        runtimeCloudName = prefs.getString(KEY_CLOUD_NAME, "").orEmpty().trim()
        runtimeUploadPreset = prefs.getString(KEY_UPLOAD_PRESET, "").orEmpty().trim()
    }

    fun updateRuntimeConfig(context: Context?, cloudName: String, uploadPreset: String) {
        val cleanCloud = cloudName.trim()
        val cleanPreset = uploadPreset.trim()
        runtimeCloudName = cleanCloud
        runtimeUploadPreset = cleanPreset
        context?.applicationContext
            ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_CLOUD_NAME, cleanCloud)
            ?.putString(KEY_UPLOAD_PRESET, cleanPreset)
            ?.apply()
    }

    fun isBuildConfigConfigured(): Boolean {
        val buildCloud = BuildConfig.CLOUDINARY_CLOUD_NAME.trim()
        val buildPreset = BuildConfig.CLOUDINARY_UPLOAD_PRESET.trim()
        return isRealValue(buildCloud, PLACEHOLDER_CLOUD_NAME) &&
            isRealValue(buildPreset, PLACEHOLDER_UPLOAD_PRESET)
    }

    fun currentCloudName(): String {
        val runtime = runtimeCloudName.trim().removeSurrounding("\"").removeSurrounding("'")
        if (isRealValue(runtime, PLACEHOLDER_CLOUD_NAME)) return runtime
        val buildCloud = BuildConfig.CLOUDINARY_CLOUD_NAME.trim().removeSurrounding("\"").removeSurrounding("'")
        return buildCloud.takeIf { isRealValue(it, PLACEHOLDER_CLOUD_NAME) }.orEmpty()
    }

    fun currentUploadPreset(): String {
        val runtime = runtimeUploadPreset.trim().removeSurrounding("\"").removeSurrounding("'")
        if (isRealValue(runtime, PLACEHOLDER_UPLOAD_PRESET)) return runtime
        val buildPreset = BuildConfig.CLOUDINARY_UPLOAD_PRESET.trim().removeSurrounding("\"").removeSurrounding("'")
        return buildPreset.takeIf { isRealValue(it, PLACEHOLDER_UPLOAD_PRESET) }.orEmpty()
    }

    fun isConfigured(): Boolean =
        currentCloudName().isNotBlank() && currentUploadPreset().isNotBlank()

    suspend fun uploadImageBytes(
        bytes: ByteArray,
        folder: String = "desa_ukir"
    ): String = withContext(Dispatchers.IO) {
        val cloudName = currentCloudName()
        val uploadPreset = currentUploadPreset()

        if (cloudName.isBlank() || uploadPreset.isBlank()) {
            throw CloudinaryConfigMissingException(
                "Konfigurasi Cloudinary belum diatur. Admin dapat mengaturnya langsung melalui menu Profil -> Pengaturan Media Cloud, atau isi Secrets di AI Studio."
            )
        }

        require(bytes.isNotEmpty()) { "Data gambar kosong." }

        val requestBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("upload_preset", uploadPreset)
            .addFormDataPart("folder", folder)
            .addFormDataPart(
                "file",
                "desa_${System.currentTimeMillis()}.jpg",
                bytes.toRequestBody("image/jpeg".toMediaType())
            )
            .build()

        val request = Request.Builder()
            .url("https://api.cloudinary.com/v1_1/$cloudName/image/upload")
            .post(requestBody)
            .build()

        client.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(rawBody) }.getOrNull()
            if (!response.isSuccessful) {
                val errMsg = json?.optJSONObject("error")?.optString("message")
                    ?.takeIf { it.isNotBlank() }
                    ?: "HTTP ${response.code}"
                val isCredentialMismatch =
                    response.code in listOf(400, 401, 403, 404) &&
                        (errMsg.contains("preset", ignoreCase = true) ||
                            errMsg.contains("cloud", ignoreCase = true) ||
                            errMsg.contains("not found", ignoreCase = true) ||
                            errMsg.contains("invalid", ignoreCase = true) ||
                            errMsg.contains("api_key", ignoreCase = true))
                if (isCredentialMismatch) {
                    throw CloudinaryConfigMissingException(
                        "Konfigurasi Cloudinary tidak valid ($errMsg). Silakan periksa kembali Cloud Name & Upload Preset (Unsigned)."
                    )
                }
                throw IllegalStateException(
                    "Upload gambar ke Cloudinary gagal ($errMsg). Periksa Cloud Name dan Upload Preset (Unsigned) di Pengaturan Media Cloud atau panel Secrets AI Studio."
                )
            }

            val secureUrl = json?.optString("secure_url").orEmpty().trim()
            val fallbackUrl = json?.optString("url").orEmpty().trim()
                .replaceFirst("http://", "https://")
            val finalUrl = secureUrl.ifBlank { fallbackUrl }
            require(finalUrl.startsWith("https://")) {
                "Cloudinary tidak mengembalikan URL gambar yang valid."
            }
            finalUrl
        }
    }

    private fun isRealValue(value: String, placeholder: String): Boolean {
        val clean = value.trim()
        return clean.isNotEmpty() &&
            clean != placeholder &&
            !clean.startsWith("MY_", ignoreCase = true) &&
            !clean.startsWith("YOUR_", ignoreCase = true)
    }
}
