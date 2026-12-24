package com.ultimatepro.data.photos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.gson.Gson
import com.ultimatepro.data.repository.CrmRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * David 2026-12-22: once a job photo is taken, the tech is done. The photo is shrunk and kept in
 * the app's own storage with its job and Before/After spot, then a WorkManager job uploads it in
 * the background: leaving the screen, closing the app or losing signal does not lose it, and it
 * lands in the right spot by itself. Each photo has its own id (client_id), so a retry after an
 * upload that did reach the server never adds it twice (server: uploads.js, migration 0082).
 *
 * Kept on disk as <id>.jpg + <id>.json under files/photo_queue. Not under cache (Android may clear it).
 */
data class PendingPhoto(
    val id: String,
    val jobId: String,
    val purpose: String,
    val createdAt: Long,
    val companyId: String? = null, val email: String? = null,   // where and by whom it was taken (null: kept before 2026-12-24)
    val failed: String? = null,   // set when the server refused it for good (shown with Retry / Remove)
) {
    @Transient var file: File? = null
}

object PhotoUploadQueue {
    private const val MAX_SIDE = 2048       // long side in px: sharp on a phone, a few hundred KB
    private const val JPEG_QUALITY = 85
    private val gson = Gson()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _items = MutableStateFlow<List<PendingPhoto>>(emptyList())
    /** Every photo not yet on the server, all jobs. The job screen filters by job id. */
    val items: StateFlow<List<PendingPhoto>> = _items

    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "photo_queue").also { it.mkdirs() }

    fun refresh(ctx: Context) {
        val d = dir(ctx)
        _items.value = (d.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).mapNotNull { j ->
            runCatching { gson.fromJson(j.readText(), PendingPhoto::class.java) }.getOrNull()
                ?.also { it.file = File(d, "${it.id}.jpg") }
                ?.takeIf { it.file?.exists() == true }
        }.sortedBy { it.createdAt }
    }

    /**
     * Keep the photo and queue its upload. Runs off the main thread; returns at once.
     * [saveOriginalToGallery] is called with the original bytes (camera photos only).
     */
    fun add(ctx: Context, jobId: String, purpose: String, source: Uri, saveOriginalToGallery: ((ByteArray) -> Unit)? = null) {
        val app = ctx.applicationContext
        scope.launch {
            val bytes = runCatching { app.contentResolver.openInputStream(source)?.use { it.readBytes() } }.getOrNull() ?: return@launch
            saveOriginalToGallery?.let { runCatching { it(bytes) } }
            val id = UUID.randomUUID().toString().replace("-", "")
            val d = dir(app)
            val jpg = File(d, "$id.jpg")
            if (!shrink(bytes, jpg)) jpg.writeBytes(bytes)   // could not decode: send it as it is
            // It stays with the company it was taken in, also when the person switches before it is up.
            val place = EntryPointAccessors.fromApplication(app, PhotoUploadEntryPoint::class.java).repo().place.first()
            File(d, "$id.json").writeText(gson.toJson(PendingPhoto(id, jobId, purpose, System.currentTimeMillis(), place?.companyId, place?.email)))
            refresh(app)
            schedule(app, id)
        }
    }

    fun retry(ctx: Context, id: String) {
        val app = ctx.applicationContext
        scope.launch {
            val meta = File(dir(app), "$id.json")
            runCatching { gson.fromJson(meta.readText(), PendingPhoto::class.java) }.getOrNull()?.let {
                meta.writeText(gson.toJson(it.copy(failed = null)))
            }
            refresh(app)
            schedule(app, id)
        }
    }

    fun remove(ctx: Context, id: String) {
        val app = ctx.applicationContext
        WorkManager.getInstance(app).cancelUniqueWork("photo-$id")
        scope.launch { File(dir(app), "$id.jpg").delete(); File(dir(app), "$id.json").delete(); refresh(app) }
    }

    /** At app start: make sure every kept photo has its upload queued (WorkManager keeps them anyway). */
    fun resumeAll(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch { refresh(app); _items.value.filter { it.failed == null }.forEach { schedule(app, it.id, ExistingWorkPolicy.KEEP) } }
    }

    private fun schedule(ctx: Context, id: String, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        val req = OneTimeWorkRequestBuilder<PhotoUploadWorker>()
            .setInputData(workDataOf("id" to id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag("photo-upload")
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("photo-$id", policy, req)
    }

    /** Down-size to MAX_SIDE, upright (EXIF), JPEG. False when the bytes are not a readable image. */
    private fun shrink(bytes: ByteArray, out: File): Boolean = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
        val scale = MAX_SIDE.toFloat() / maxOf(decoded.width, decoded.height)
        val rotation = runCatching {
            when (ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        val m = Matrix().apply { if (scale < 1f) postScale(scale, scale); if (rotation != 0f) postRotate(rotation) }
        val bmp = if (m.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        if (bmp !== decoded) bmp.recycle()
        decoded.recycle()
        true
    }.getOrDefault(false)

    internal fun read(ctx: Context, id: String): PendingPhoto? {
        val d = dir(ctx)
        return runCatching { gson.fromJson(File(d, "$id.json").readText(), PendingPhoto::class.java) }.getOrNull()
            ?.also { it.file = File(d, "$id.jpg") }?.takeIf { it.file?.exists() == true }
    }

    internal fun done(ctx: Context, id: String) {
        val d = dir(ctx); File(d, "$id.jpg").delete(); File(d, "$id.json").delete(); refresh(ctx)
    }

    internal fun markFailed(ctx: Context, p: PendingPhoto, why: String) {
        File(dir(ctx), "${p.id}.json").writeText(gson.toJson(p.copy(failed = why)))
        refresh(ctx)
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface PhotoUploadEntryPoint { fun repo(): CrmRepository }

/** Uploads one kept photo. Network trouble or a server hiccup = try again later; a refusal = keep it, marked. */
class PhotoUploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): androidx.work.ListenableWorker.Result {
        val id = inputData.getString("id") ?: return androidx.work.ListenableWorker.Result.failure()
        val p = PhotoUploadQueue.read(applicationContext, id) ?: return androidx.work.ListenableWorker.Result.success()
        val repo = EntryPointAccessors.fromApplication(applicationContext, PhotoUploadEntryPoint::class.java).repo()
        val part = MultipartBody.Part.createFormData("file", "photo.jpg", p.file!!.asRequestBody("image/jpeg".toMediaTypeOrNull()))
        return when (val r = repo.uploadKept(part, p.purpose, p.jobId, p.id, p.companyId, p.email)) {
            null -> androidx.work.ListenableWorker.Result.retry()
            is com.ultimatepro.data.repository.Result.Success -> { PhotoUploadQueue.done(applicationContext, id); androidx.work.ListenableWorker.Result.success() }
            is com.ultimatepro.data.repository.Result.Error -> when {
                // No signal, timeout, server busy or signed out: keep it and try again (backoff).
                r.code == 0 || r.code == 401 || r.code == 408 || r.code == 429 || r.code >= 500 -> androidx.work.ListenableWorker.Result.retry()
                // The server refused it (no permission, bad file, job gone): keep the photo, show it.
                else -> { PhotoUploadQueue.markFailed(applicationContext, p, r.message); androidx.work.ListenableWorker.Result.failure() }
            }
        }
    }
}
