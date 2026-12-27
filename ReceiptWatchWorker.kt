package com.future.rased

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONArray
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ReceiptWatchWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_MONITORING, true)) {
            return Result.success()
        }

        try {
            scanRecentMedia(applicationContext, maxCount = 15)
        } catch (_: Exception) {
            // Do not crash background worker
        } finally {
            // Re-arm watcher so it keeps monitoring new receipts continuously
            scheduleWatcher(applicationContext)
        }
        return Result.success()
    }

    companion object {
        const val PREFS_NAME = "rased_native_prefs"
        const val KEY_MONITORING = "monitoring_enabled"
        const val KEY_LAST_DATE_ADDED = "last_media_date_added"
        const val KEY_SEEN_HASHES = "seen_hashes_json"
        const val KEY_PENDING_QUEUE = "pending_receipts_json"
        private const val WORK_NAME = "rased_media_watcher"

        fun scheduleWatcher(context: Context) {
            val constraints = Constraints.Builder()
                .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
                .setTriggerContentUpdateDelay(2, TimeUnit.SECONDS)
                .setTriggerContentMaxDelay(10, TimeUnit.SECONDS)
                .build()

            val req = OneTimeWorkRequestBuilder<ReceiptWatchWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                req
            )
        }

        fun cancelWatcher(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }

        fun sha256(bytes: ByteArray): String {
            val md = MessageDigest.getInstance("SHA-256")
            return md.digest(bytes).joinToString("") { "%02x".format(it) }.take(24)
        }

        fun scanRecentMedia(context: Context, maxCount: Int = 20): Int {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastAdded = prefs.getLong(KEY_LAST_DATE_ADDED, 0L)
            val seenArr = try { JSONArray(prefs.getString(KEY_SEEN_HASHES, "[]")) } catch (_: Exception) { JSONArray() }
            val seen = mutableSetOf<String>()
            for (i in 0 until seenArr.length()) seen.add(seenArr.optString(i))

            val queue = try { JSONArray(prefs.getString(KEY_PENDING_QUEUE, "[]")) } catch (_: Exception) { JSONArray() }

            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.WIDTH,
                MediaStore.Images.Media.HEIGHT
            )
            val selection = "${MediaStore.Images.Media.DATE_ADDED} > ?"
            val selectionArgs = arrayOf(lastAdded.toString())
            val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

            var newestDate = lastAdded
            var detected = 0

            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val wCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val hCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)

                var checked = 0
                while (cursor.moveToNext() && checked < maxCount) {
                    checked++
                    val id = cursor.getLong(idCol)
                    val dateAdded = cursor.getLong(dateCol)
                    val w = cursor.getInt(wCol)
                    val h = cursor.getInt(hCol)
                    if (dateAdded > newestDate) newestDate = dateAdded

                    // Fast pre-filter: skip tiny icons/thumbnails or wide landscape photos
                    if (w > 0 && h > 0 && (w < 280 || h < 350 || w.toFloat() / h > 1.6f)) {
                        continue
                    }

                    val uri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                    val bytes = try {
                        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    } catch (_: Exception) { null } ?: continue

                    val hash = sha256(bytes)
                    if (seen.contains(hash)) continue

                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                    val rawText = try { ReceiptOcrEngine.recognize(context, bmp) } finally { bmp.recycle() }
                    val parsed = ReceiptParser.parse(rawText)

                    seen.add(hash)
                    if (parsed.isReceipt) {
                        val json = parsed.toJson(imageDataUrl = null, sha256 = hash).apply {
                            put("sourceUri", uri.toString())
                        }
                        queue.put(json)
                        detected++
                    }
                }
            }

            val updatedSeen = JSONArray()
            seen.toList().takeLast(300).forEach { updatedSeen.put(it) }

            prefs.edit()
                .putLong(KEY_LAST_DATE_ADDED, newestDate)
                .putString(KEY_SEEN_HASHES, updatedSeen.toString())
                .putString(KEY_PENDING_QUEUE, queue.toString())
                .apply()

            return detected
        }
    }
}
