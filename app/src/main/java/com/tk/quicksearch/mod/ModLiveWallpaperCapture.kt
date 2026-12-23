package com.tk.quicksearch.mod

import android.accessibilityservice.AccessibilityService
import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.annotation.RequiresApi
import com.tk.quicksearch.shared.util.WallpaperUtils
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** mod: live wallpaper capture (Patch 13, 13k). Opt-in; no thumbnail fallback. */
object ModLiveWallpaperCapture {
    private const val TAG = "ModLiveCapture"
    private const val PREFS = "mod_live_capture"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PENDING = "pending"
    private const val KEY_LAST_EVENT = "last_event"
    private const val KEY_LAST_RESULT = "last_result"
    private const val DIR = "mod_live_capture"
    private const val SETTLE_MS = 1200L
    private const val RETRY_MS = 1000L
    private const val FORCE_DELAY_MS = 3000L
    private const val MAX_ATTEMPTS = 3
    private const val MAX_FILES = 8

    @Volatile private var appContext: Context? = null
    @Volatile private var service: AccessibilityService? = null
    @Volatile private var onSubscriptionChanged: (() -> Unit)? = null
    @Volatile private var lastPackage: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingCapture: Runnable? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun stamp(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    private fun record(context: Context, key: String, text: String) {
        prefs(context).edit().putString(key, stamp() + "  " + text).apply()
        Log.i(TAG, key + ": " + text)
    }

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        val pending = enabled && isLiveWallpaper(context) && !hasCaptureForCurrent(context)
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).putBoolean(KEY_PENDING, pending).apply()
        WallpaperUtils.invalidateWallpaperCache()
        notifySubscription()
    }

    private fun isPending(context: Context): Boolean = prefs(context).getBoolean(KEY_PENDING, false)

    private fun setPending(context: Context, pending: Boolean) {
        if (isPending(context) == pending) return
        prefs(context).edit().putBoolean(KEY_PENDING, pending).apply()
        notifySubscription()
    }

    val isActive: Boolean
        get() {
            val context = appContext ?: return false
            return isEnabled(context) && isPending(context)
        }

    fun isLiveWallpaper(context: Context): Boolean =
        runCatching { WallpaperManager.getInstance(context).wallpaperInfo != null }.getOrDefault(false)

    private fun currentKey(context: Context): String? = runCatching {
        val manager = WallpaperManager.getInstance(context)
        val info = manager.wallpaperInfo ?: return@runCatching null
        val id = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM) else 0
        sanitize(info.component.flattenToShortString() + "_" + id)
    }.getOrNull()

    private fun sanitize(raw: String): String =
        raw.map { if (it.isLetterOrDigit() || it == '.' || it == '_' || it == '-') it else '_' }.joinToString("")

    private fun captureDir(context: Context): File = File(context.applicationContext.filesDir, DIR)

    private fun captureFile(context: Context, key: String): File = File(captureDir(context), key + ".jpg")

    fun hasCaptureForCurrent(context: Context): Boolean {
        val key = currentKey(context) ?: return false
        return captureFile(context, key).exists()
    }

    /** Called from WallpaperUtils.loadWallpaperBitmap. Null means use the normal path. */
    fun loadBitmap(context: Context, divisor: Int, maxDimension: Int): Bitmap? {
        if (!isEnabled(context)) return null
        val key = currentKey(context) ?: return null
        val file = captureFile(context, key)
        if (file.exists()) {
            decode(file, divisor, maxDimension)?.let { return it }
        }
        setPending(context, true)
        return null // no thumbnail fallback (Patch 13j)
    }

    fun requestRecapture(context: Context) {
        currentKey(context)?.let { captureFile(context, it).delete() }
        WallpaperUtils.invalidateWallpaperCache()
        if (isEnabled(context) && isLiveWallpaper(context)) {
            prefs(context).edit().putBoolean(KEY_PENDING, true).apply()
            notifySubscription()
        }
    }

    private fun decode(file: File, divisor: Int, maxDimension: Int): Bitmap? = runCatching {
        val options = BitmapFactory.Options().apply {
            inSampleSize = divisor.coerceAtLeast(1)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, options) ?: return@runCatching null
        fitWithin(decoded, maxDimension)
    }.getOrNull()

    private fun fitWithin(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (maxDimension <= 0 || longest <= maxDimension) return bitmap
        val scale = maxDimension.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    fun attach(service: AccessibilityService, onSubscriptionChanged: () -> Unit) {
        this.appContext = service.applicationContext
        this.service = service
        this.onSubscriptionChanged = onSubscriptionChanged
    }

    fun detach() {
        cancelScheduled()
        service = null
        onSubscriptionChanged = null
    }

    private fun notifySubscription() {
        val callback = onSubscriptionChanged ?: return
        mainHandler.post { runCatching { callback() } }
    }

    fun onWindowStateChanged(service: AccessibilityService, event: AccessibilityEvent?) {
        if (event == null) return
        val context = service.applicationContext
        if (!isEnabled(context)) return
        val pkg = event.packageName?.toString() ?: return
        val launcher = defaultLauncherPackage(context)
        // Small floating windows (speed meters, bubbles, popups) must not cancel a capture.
        if (pkg != launcher && !event.isFullScreen) return
        lastPackage = pkg
        if (isPending(context)) record(context, KEY_LAST_EVENT, pkg)
        cancelScheduled()
        if (!isPending(context) || launcher == null || pkg != launcher) return
        schedule(service, launcher, SETTLE_MS, 1, false)
    }

    private fun schedule(service: AccessibilityService, launcher: String?, delay: Long, attempt: Int, force: Boolean) {
        cancelScheduled()
        val task = Runnable { captureNow(service, launcher, attempt, force) }
        pendingCapture = task
        mainHandler.postDelayed(task, delay)
    }

    private fun cancelScheduled() {
        pendingCapture?.let { mainHandler.removeCallbacks(it) }
        pendingCapture = null
    }

    /** Manual capture: whatever is on screen in 3 seconds. Returns false when it can't run. */
    fun captureSoon(context: Context): Boolean {
        val s = service
        if (s == null) {
            record(context, KEY_LAST_RESULT, "service not running - turn it off and on")
            return false
        }
        if (!isEnabled(context)) return false
        val launcher = defaultLauncherPackage(context)
        mainHandler.post { schedule(s, launcher, FORCE_DELAY_MS, 1, true) }
        return true
    }

    fun defaultLauncherPackage(context: Context): String? = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        resolved?.activityInfo?.packageName?.takeIf { it != "android" }
    }.getOrNull()

    private fun captureNow(service: AccessibilityService, launcher: String?, attempt: Int, force: Boolean) {
        pendingCapture = null
        val context = service.applicationContext
        if (!isEnabled(context)) return
        if (!force) {
            if (!isPending(context)) return
            if (lastPackage != launcher) {
                record(context, KEY_LAST_RESULT, "skipped: " + (lastPackage ?: "unknown") + " was in front")
                return
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            record(context, KEY_LAST_RESULT, "needs Android 11 or newer")
            return
        }
        val key = currentKey(context)
        if (key == null) {
            record(context, KEY_LAST_RESULT, "no live wallpaper active")
            setPending(context, false)
            return
        }
        try {
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                service.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        handleScreenshot(context, key, result)
                    }

                    override fun onFailure(errorCode: Int) {
                        val reason = errorText(errorCode)
                        record(context, KEY_LAST_RESULT, "failed: " + reason + " (attempt " + attempt + ")")
                        if (attempt < MAX_ATTEMPTS) {
                            schedule(service, launcher, RETRY_MS, attempt + 1, force)
                        } else {
                            Toast.makeText(context, "Live wallpaper capture failed: " + reason, Toast.LENGTH_LONG).show()
                        }
                    }
                },
            )
        } catch (e: Exception) {
            record(context, KEY_LAST_RESULT, "error: " + e.javaClass.simpleName + " " + (e.message ?: ""))
        }
    }

    private fun errorText(code: Int): String = when (code) {
        1 -> "internal error"
        2 -> "no screenshot access - turn the service off and on"
        3 -> "too soon after the last screenshot"
        4 -> "invalid display"
        5 -> "invalid window"
        6 -> "secure window on screen"
        else -> "code " + code
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun handleScreenshot(context: Context, key: String, result: AccessibilityService.ScreenshotResult) {
        val buffer = result.hardwareBuffer
        try {
            val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
            val software = hardware?.copy(Bitmap.Config.ARGB_8888, false)
            if (software == null) {
                record(context, KEY_LAST_RESULT, "failed: could not read screenshot pixels")
                return
            }
            val cropped = cropSystemBars(software)
            val dir = captureDir(context)
            if (!dir.exists()) dir.mkdirs()
            FileOutputStream(captureFile(context, key)).use { cropped.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            prune(dir)
            setPending(context, false)
            WallpaperUtils.invalidateWallpaperCache()
            record(context, KEY_LAST_RESULT, "saved")
            Toast.makeText(context, "Live wallpaper captured", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            record(context, KEY_LAST_RESULT, "error saving: " + e.javaClass.simpleName)
        } finally {
            runCatching { buffer.close() }
        }
    }

    private fun cropSystemBars(bitmap: Bitmap): Bitmap {
        val top = systemDimen("status_bar_height")
        val bottom = systemDimen("navigation_bar_height")
        val height = bitmap.height - top - bottom
        if (top < 0 || bottom < 0 || height <= bitmap.height / 2) return bitmap
        return Bitmap.createBitmap(bitmap, 0, top, bitmap.width, height)
    }

    private fun systemDimen(name: String): Int = runCatching {
        val res = Resources.getSystem()
        val id = res.getIdentifier(name, "dimen", "android")
        if (id > 0) res.getDimensionPixelSize(id) else 0
    }.getOrDefault(0)

    private fun prune(dir: File) {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_FILES).forEach { it.delete() }
    }

    fun statusText(context: Context): String {
        val live = isLiveWallpaper(context)
        val p = prefs(context)
        val lines = mutableListOf<String>()
        lines += "Live wallpaper active: " + (if (live) "yes" else "no")
        lines += "Accessibility service running: " + (if (service != null) "yes" else "no")
        lines += "Default launcher: " + (defaultLauncherPackage(context) ?: "not detected")
        if (live) lines += "Capture for this wallpaper: " + (if (hasCaptureForCurrent(context)) "saved" else "not yet")
        lines += "Waiting to capture: " + (if (isEnabled(context) && isPending(context)) "yes - go to your home screen" else "no")
        lines += "Last event: " + (p.getString(KEY_LAST_EVENT, null) ?: "none")
        lines += "Last result: " + (p.getString(KEY_LAST_RESULT, null) ?: "none")
        return lines.joinToString("\n")
    }
}
