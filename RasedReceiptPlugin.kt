package com.future.rased

import android.Manifest
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Base64
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.PermissionState
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray

@CapacitorPlugin(
    name = "RasedReceipt",
    permissions = [
        Permission(
            alias = "media",
            strings = [Manifest.permission.READ_MEDIA_IMAGES]
        ),
        Permission(
            alias = "storage",
            strings = [Manifest.permission.READ_EXTERNAL_STORAGE]
        )
    ]
)
class RasedReceiptPlugin : Plugin() {

    private val scope = CoroutineScope(Dispatchers.IO)

    private fun requiredAlias(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) "media" else "storage"
    }

    @PluginMethod
    fun startMonitoring(call: PluginCall) {
        val alias = requiredAlias()
        if (getPermissionState(alias) != PermissionState.GRANTED) {
            requestPermissionForAlias(alias, call, "onMediaPermResult")
            return
        }
        enableAndScan(call)
    }

    @PermissionCallback
    private fun onMediaPermResult(call: PluginCall) {
        val alias = requiredAlias()
        if (getPermissionState(alias) == PermissionState.GRANTED) {
            enableAndScan(call)
        } else {
            call.reject("تم رفض صلاحية الوصول إلى الصور")
        }
    }

    private fun enableAndScan(call: PluginCall) {
        val ctx = context
        val prefs = ctx.getSharedPreferences(ReceiptWatchWorker.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(ReceiptWatchWorker.KEY_MONITORING, true).apply()
        ReceiptWatchWorker.scheduleWatcher(ctx)

        scope.launch {
            val found = ReceiptWatchWorker.scanRecentMedia(ctx, maxCount = 20)
            val ret = JSObject().apply {
                put("monitoring", true)
                put("detectedNow", found)
            }
            call.resolve(ret)
        }
    }

    @PluginMethod
    fun stopMonitoring(call: PluginCall) {
        val ctx = context
        val prefs = ctx.getSharedPreferences(ReceiptWatchWorker.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(ReceiptWatchWorker.KEY_MONITORING, false).apply()
        ReceiptWatchWorker.cancelWatcher(ctx)
        call.resolve(JSObject().apply { put("monitoring", false) })
    }

    @PluginMethod
    fun pullPendingReceipts(call: PluginCall) {
        val prefs = context.getSharedPreferences(ReceiptWatchWorker.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(ReceiptWatchWorker.KEY_PENDING_QUEUE, "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val jsArr = JSArray()
        for (i in 0 until arr.length()) {
            jsArr.put(arr.getJSONObject(i))
        }
        prefs.edit().putString(ReceiptWatchWorker.KEY_PENDING_QUEUE, "[]").apply()
        call.resolve(JSObject().apply { put("items", jsArr) })
    }

    @PluginMethod
    fun scanNow(call: PluginCall) {
        val alias = requiredAlias()
        if (getPermissionState(alias) != PermissionState.GRANTED) {
            requestPermissionForAlias(alias, call, "onMediaPermResult")
            return
        }
        scope.launch {
            val found = ReceiptWatchWorker.scanRecentMedia(context, maxCount = 25)
            call.resolve(JSObject().apply { put("detectedNow", found) })
        }
    }

    @PluginMethod
    fun scanImageBase64(call: PluginCall) {
        val dataUrl = call.getString("base64")
        if (dataUrl.isNullOrBlank()) {
            call.reject("صورة فارغة")
            return
        }
        scope.launch {
            try {
                val pure = if (dataUrl.contains(",")) dataUrl.substringAfter(",") else dataUrl
                val bytes = Base64.decode(pure, Base64.DEFAULT)
                val hash = ReceiptWatchWorker.sha256(bytes)
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp == null) {
                    call.reject("تعذر فك الصورة")
                    return@launch
                }
                val rawText = try { ReceiptOcrEngine.recognize(context, bmp) } finally { bmp.recycle() }
                val parsed = ReceiptParser.parse(rawText)
                call.resolve(JSObject(parsed.toJson(null, hash).toString()))
            } catch (e: Exception) {
                call.reject("فشل OCR: ${e.message}")
            }
        }
    }
}
