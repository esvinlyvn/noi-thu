package vn.noithu.onetbot

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager

/**
 * Chụp màn hình dự phòng bằng MediaProjection (dùng khi takeScreenshot của Trợ năng lỗi,
 * thường gặp trên giả lập). Ảnh mới nhất luôn được giữ sẵn để BotService lấy.
 */
class ProjectionService : Service() {

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var curW = 0
    private var curH = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try { startAsForeground() } catch (t: Throwable) {
            Logger.e("startForeground lỗi", t); stopSelf(); return START_NOT_STICKY
        }
        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        if (code != Activity.RESULT_OK || data == null) {
            Logger.w("ProjectionService: không có quyền chụp (code=$code)")
            stopSelf(); return START_NOT_STICKY
        }
        try {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val p = mpm.getMediaProjection(code, data)
            projection = p
            thread = HandlerThread("projection").also { it.start() }
            val h = Handler(thread!!.looper)
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    Logger.w("MediaProjection bị dừng")
                    instance = null
                    release()
                }
            }, h)
            setup(h)
            instance = this
            Logger.i("MediaProjection sẵn sàng ${curW}x$curH")
        } catch (t: Throwable) {
            Logger.e("Không khởi động được MediaProjection", t)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun realSize(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val b = wm.maximumWindowMetrics.bounds
        // hướng hiện tại
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
        return if (dm.widthPixels > 0) dm.widthPixels to dm.heightPixels else b.width() to b.height()
    }

    private fun setup(h: Handler) {
        val (w, hh) = realSize()
        curW = w; curH = hh
        reader?.close()
        val r = ImageReader.newInstance(w, hh, PixelFormat.RGBA_8888, 2)
        reader = r
        val dpi = resources.displayMetrics.densityDpi
        if (display == null) {
            display = projection!!.createVirtualDisplay(
                "onetbot", w, hh, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, h,
            )
        } else {
            display!!.resize(w, hh, dpi)
            display!!.surface = r.surface
        }
    }

    /** Lấy khung hình mới nhất (xử lý cả khi xoay màn hình). */
    @Synchronized
    fun grab(): BotService.Frame? {
        val (w, hh) = realSize()
        if (w != curW || hh != curH) {
            thread?.let { setup(Handler(it.looper)) }
            Thread.sleep(250)
        }
        val r = reader ?: return null
        var img = r.acquireLatestImage()
        var tries = 0
        while (img == null && tries < 10) { Thread.sleep(50); img = r.acquireLatestImage(); tries++ }
        if (img == null) return null
        img.use { im ->
            val plane = im.planes[0]
            val buf = plane.buffer
            val ps = plane.pixelStride
            val rs = plane.rowStride
            val iw = im.width; val ih = im.height
            val px = IntArray(iw * ih)
            for (y in 0 until ih) {
                var o = y * rs
                val base = y * iw
                for (x in 0 until iw) {
                    val rr = buf.get(o).toInt() and 0xff
                    val gg = buf.get(o + 1).toInt() and 0xff
                    val bb = buf.get(o + 2).toInt() and 0xff
                    px[base + x] = (0xff shl 24) or (rr shl 16) or (gg shl 8) or bb
                    o += ps
                }
            }
            return BotService.Frame(px, iw, ih)
        }
    }

    private fun startAsForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("cap", "Chụp màn hình", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "cap")
            .setContentTitle("Onet Bot đang chụp màn hình")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    private fun release() {
        runCatching { display?.release() }; display = null
        runCatching { reader?.close() }; reader = null
        runCatching { thread?.quitSafely() }; thread = null
    }

    override fun onDestroy() {
        instance = null
        runCatching { projection?.stop() }
        release()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        @Volatile var instance: ProjectionService? = null

        fun start(ctx: Context, code: Int, data: Intent) {
            ctx.startForegroundService(Intent(ctx, ProjectionService::class.java)
                .putExtra(EXTRA_CODE, code).putExtra(EXTRA_DATA, data))
        }
    }
}
