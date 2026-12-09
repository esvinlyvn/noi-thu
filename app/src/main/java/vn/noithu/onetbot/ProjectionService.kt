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
    private val lock = Any()
    private var latest: android.media.Image? = null
    private var latestAt = 0L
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
            BotService.instance?.let { if (!it.isRunning()) it.setStatus("Đã bật chụp màn hình – bấm ▦ chỉnh lưới hoặc ▶ chạy") }
        } catch (t: Throwable) {
            Logger.e("Không khởi động được MediaProjection", t)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun realSize(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
        return dm.widthPixels to dm.heightPixels
    }

    private fun setup(h: Handler) {
        val (w, hh) = realSize()
        curW = w; curH = hh
        synchronized(lock) { latest?.close(); latest = null }
        reader?.close()
        val r = ImageReader.newInstance(w, hh, PixelFormat.RGBA_8888, 3)
        // giữ lại khung hình mới nhất (màn hình đứng yên thì không có khung mới)
        r.setOnImageAvailableListener({ rd ->
            try {
                val img = rd.acquireLatestImage() ?: return@setOnImageAvailableListener
                synchronized(lock) { latest?.close(); latest = img; latestAt = android.os.SystemClock.uptimeMillis() }
            } catch (t: Throwable) { Logger.e("ImageReader lỗi", t) }
        }, h)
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
        val asked = android.os.SystemClock.uptimeMillis()
        val (w, hh) = realSize()
        if (w != curW || hh != curH) {
            thread?.let { setup(Handler(it.looper)) }
            Thread.sleep(250)
        }
        // Ưu tiên khung hình sinh ra SAU lúc gọi (tránh ảnh cũ trước cú bấm). Màn hình đứng yên thì
        // không có khung mới → sau 700 ms dùng khung gần nhất (lúc đó nó chính là màn hình hiện tại).
        val deadline = System.currentTimeMillis() + 2000
        val freshUntil = System.currentTimeMillis() + 700
        while (true) {
            synchronized(lock) {
                val im = latest
                if (im != null && im.width == curW && im.height == curH &&
                    (latestAt > asked || System.currentTimeMillis() > freshUntil)) return toFrame(im)
            }
            if (System.currentTimeMillis() > deadline) return null
            Thread.sleep(50)
        }
    }

    private fun toFrame(im: android.media.Image): BotService.Frame {
        val plane = im.planes[0]
        val buf = plane.buffer
        val ps = plane.pixelStride
        val rs = plane.rowStride
        val iw = im.width; val ih = im.height
        val px = IntArray(iw * ih)
        val row = ByteArray(rs)
        for (y in 0 until ih) {
            buf.position(y * rs)
            buf.get(row, 0, minOf(rs, buf.remaining()))
            var o = 0
            val base = y * iw
            for (x in 0 until iw) {
                px[base + x] = (0xff shl 24) or ((row[o].toInt() and 0xff) shl 16) or
                    ((row[o + 1].toInt() and 0xff) shl 8) or (row[o + 2].toInt() and 0xff)
                o += ps
            }
        }
        return BotService.Frame(px, iw, ih)
    }

    private fun startAsForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val b = if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("cap", "Chụp màn hình", NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this, "cap")
        } else @Suppress("DEPRECATION") Notification.Builder(this)
        val n = b.setContentTitle("Onet Bot đang chụp màn hình")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    private fun release() {
        synchronized(lock) { latest?.close(); latest = null }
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
            val i = Intent(ctx, ProjectionService::class.java).putExtra(EXTRA_CODE, code).putExtra(EXTRA_DATA, data)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
    }
}
