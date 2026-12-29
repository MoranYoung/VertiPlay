package dev.vertiplay.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import dev.vertiplay.R
import dev.vertiplay.data.Settings
import dev.vertiplay.data.Special
import dev.vertiplay.diag.Logger
import dev.vertiplay.overlay.OverlayController
import dev.vertiplay.shizuku.ShizukuManager
import dev.vertiplay.ui.MainActivity

/**
 * Foreground-сервис: держит оверлеи, связь с UserService, уведомление с действиями
 * «Пауза», «Сброс экрана», «Открыть».
 */
class VertiPlayService : Service(), ShizukuManager.Listener {
    lateinit var overlay: OverlayController
        private set
    private lateinit var st: Settings
    private val main = Handler(Looper.getMainLooper())
    private var lastRot = -1
    private var lastW = 0
    private var lastH = 0

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            main.removeCallbacks(displayRun)
            main.postDelayed(displayRun, 150)
        }
    }

    /** Экран выключен / включён: при выключении правила снимаются (экран и маппер возвращаются в норму). */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val on = i.action != Intent.ACTION_SCREEN_OFF
            Logger.i("service", if (on) "экран включён" else "экран выключен — правила сняты")
            ShizukuManager.async { it.setInteractive(on) }
        }
    }

    private val displayRun = Runnable {
        val rot = DisplayUtil.rotation(this)
        val sz = DisplayUtil.size(this)
        if (rot != lastRot || sz[0] != lastW || sz[1] != lastH) {
            val rotChanged = rot != lastRot
            lastRot = rot; lastW = sz[0]; lastH = sz[1]
            ProfileSync.pushScreen(this)
            if (rotChanged) ProfileSync.pushAll(this)
            overlay.onDisplayChanged()
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        running = true
        st = Settings.get(this)
        createChannel()
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
        overlay = OverlayController(this)
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, main)
        ShizukuManager.addListener(this)
        val sf = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, sf, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenReceiver, sf)
        lastRot = DisplayUtil.rotation(this)
        val sz = DisplayUtil.size(this)
        lastW = sz[0]; lastH = sz[1]
        ShizukuManager.refresh()
        ShizukuManager.bind()
        Logger.i("service", "VertiPlayService запущен")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // null-интент приходит только при перезапуске системой после убийства процесса.
            // Пользователь закрыл приложение — сервис и уведомление возвращать не нужно.
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_PAUSE -> Actions.togglePause(this)
            ACTION_RESET -> Actions.emergencyReset(this)
            ACTION_BOOT -> {
                if (st.resizeActive) {
                    // экран мог остаться изменённым после перезагрузки — сбросим, как только появится Shizuku
                    ShizukuManager.markPendingReset()
                }
                ShizukuManager.refresh()
                ShizukuManager.bind()
            }
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            else -> ShizukuManager.bind()
        }
        // NOT_STICKY: после смахивания из «Недавних» или очистки памяти система не воскрешает сервис
        return START_NOT_STICKY
    }

    /** Приложение смахнули из «Недавних»: останавливаем маппер, снимаем захват геймпада, убираем уведомление. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        Logger.i("service", "задача удалена из «Недавних» — маппер остановлен")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        instance = null
        ShizukuManager.removeListener(this)
        try { unregisterReceiver(screenReceiver) } catch (_: Throwable) { }
        try { getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener) } catch (_: Throwable) { }
        overlay.destroy()
        try { getSystemService(NotificationManager::class.java).cancel(NOTIF_ID) } catch (_: Throwable) { }
        // Остановка сервиса = отпустить UserService; перед этим он вернёт размер экрана
        ShizukuManager.unbind()
        Logger.i("service", "VertiPlayService остановлен")
        super.onDestroy()
    }

    // ---------------- уведомление ----------------

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        ch.setShowBadge(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun pi(action: String, code: Int): PendingIntent = PendingIntent.getService(
        this, code, Intent(this, VertiPlayService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = when {
            !ShizukuManager.isConnected -> getString(R.string.notif_wait)
            st.paused -> getString(R.string.notif_paused)
            ShizukuManager.rulePkg.isNotEmpty() -> getString(R.string.notif_active)
            else -> getString(R.string.notif_idle)
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, getString(if (st.paused) R.string.resume else R.string.pause), pi(ACTION_PAUSE, 1)).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.reset_short), pi(ACTION_RESET, 2)).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.stop_short), pi(ACTION_STOP, 3)).build())
            .build()
    }

    fun refreshNotification() {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
        } catch (_: Throwable) { }
    }

    // ---------------- события Shizuku / UserService ----------------

    override fun onState(s: ShizukuManager.State) {
        refreshNotification()
        if (s == ShizukuManager.State.CONNECTED) ProfileSync.pushAll(this)
    }

    override fun onRule(pkg: String) {
        overlay.onRule(pkg)
        refreshNotification()
    }

    override fun onActive(mask: Long) = overlay.onActive(mask)
    override fun onPointers(data: FloatArray) = overlay.onPointers(data)
    override fun onDirections(data: FloatArray) = overlay.onDirections(data)
    override fun onStats(s: ShizukuManager.Stats) = overlay.onStats(s)

    override fun onScreen(resized: Boolean, w: Int, h: Int) {
        main.removeCallbacks(displayRun)
        main.postDelayed(displayRun, 200)
    }

    override fun onGamepad(connected: Boolean, name: String, compat: Boolean) {
        Toast.makeText(this, getString(if (connected) R.string.gamepad_connected else R.string.gamepad_disconnected, name), Toast.LENGTH_SHORT).show()
        refreshNotification()
    }

    override fun onError(msg: String) {
        Toast.makeText(this, msg.take(120), Toast.LENGTH_LONG).show()
    }

    override fun onSpecial(action: Int) {
        when (action) {
            Special.PAUSE -> {
                st.paused = !st.paused
                overlay.updateFloating()
                refreshNotification()
            }
            Special.TOGGLE_VIS -> { st.allHidden = !st.allHidden; overlay.refreshButtons() }
            Special.NEXT_PRESET -> Actions.nextPreset(this)
            Special.RESET_SCREEN -> Actions.emergencyReset(this)
            Special.OPEN_APP -> Actions.openApp(this)
            Special.SHOW_ZONES -> overlay.showZones(3000)
        }
    }

    companion object {
        const val ACTION_START = "dev.vertiplay.action.START"
        const val ACTION_PAUSE = "dev.vertiplay.action.PAUSE"
        const val ACTION_RESET = "dev.vertiplay.action.RESET"
        const val ACTION_STOP = "dev.vertiplay.action.STOP"
        const val ACTION_BOOT = "dev.vertiplay.action.BOOT"
        private const val CHANNEL = "vertiplay_main"
        private const val NOTIF_ID = 1

        @Volatile var running = false
        @Volatile var instance: VertiPlayService? = null

        fun start(ctx: Context, action: String = ACTION_START) {
            ctx.startForegroundService(Intent(ctx, VertiPlayService::class.java).setAction(action))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, VertiPlayService::class.java))
        }
    }
}
