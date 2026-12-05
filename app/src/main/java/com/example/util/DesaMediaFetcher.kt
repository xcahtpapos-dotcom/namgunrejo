package com.example.util

import android.content.Context
import android.net.Uri
import android.util.Base64
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import com.example.R
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import okio.Buffer

class DesaMediaFetcher(
    private val context: Context,
    private val mediaId: String
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        require(mediaId.isNotBlank()) { "Media ID kosong." }

        ImageStorageHelper.loadCachedMediaFile(context, mediaId)?.let { cachedFile ->
            val buffer = Buffer().write(cachedFile.readBytes())
            return SourceResult(
                source = ImageSource(buffer, context),
                mimeType = "image/jpeg",
                dataSource = DataSource.DISK
            )
        }

        val db = FirebaseFirestore.getInstance(context.getString(R.string.firestore_database_id))
        val doc = db.collection("shared_media").document(mediaId).get().await()
        val dataBase64 = doc.getString("dataBase64").orEmpty()
        val mimeType = doc.getString("mimeType") ?: "image/jpeg"

        require(dataBase64.isNotBlank()) { "Data gambar tidak ditemukan di cloud." }

        val bytes = Base64.decode(dataBase64, Base64.DEFAULT)
        require(bytes.isNotEmpty()) { "Data gambar rusak." }

        ImageStorageHelper.cacheMediaBytes(context, mediaId, bytes)
        val buffer = Buffer().write(bytes)
        return SourceResult(
            source = ImageSource(buffer, context),
            mimeType = mimeType,
            dataSource = DataSource.NETWORK
        )
    }

    class Factory(private val appContext: Context) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (!data.scheme.equals(ImageStorageHelper.MEDIA_SCHEME, ignoreCase = true)) {
                return null
            }
            val mediaId = (data.host ?: data.path?.trimStart('/')).orEmpty()
            return DesaMediaFetcher(appContext, mediaId)
        }
    }
}
