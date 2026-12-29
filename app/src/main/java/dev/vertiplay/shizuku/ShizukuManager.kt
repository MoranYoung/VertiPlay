package dev.vertiplay.shizuku

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import dev.vertiplay.BuildConfig
import dev.vertiplay.IPrivilegedService
import dev.vertiplay.IServiceCallback
import dev.vertiplay.data.Settings
import dev.vertiplay.diag.Logger
import dev.vertiplay.service.ProfileSync
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/** Состояние Shizuku, привязка UserService, раздача событий подписчикам (в главном потоке). */
object ShizukuManager {
    enum class State { NOT_INSTALLED, NOT_RUNNING, PRE_V11, OLD_VERSION, NEED_PERMISSION, DENIED, READY, BINDING, CONNECTED }

    class Stats(
        val p50: Long, val p95: Long, val p99: Long, val max: Long, val active: Int,
        val packets: Long, val dropped: Long, val injErr: Long, val jitter: Long
    )

    interface Listener {
        fun onState(s: State) {}
        fun onForeground(pkg: String, act: String, method: Int) {}
        fun onGamepad(connected: Boolean, name: String, compat: Boolean) {}
        fun onStats(s: Stats) {}
        fun onError(msg: String) {}
        fun onSpecial(action: Int) {}
        fun onPointers(data: FloatArray) {}
        fun onActive(mask: Long) {}
        fun onDirections(data: FloatArray) {}
        fun onRaw(data: IntArray) {}
        fun onScreen(resized: Boolean, w: Int, h: Int) {}
        fun onRule(pkg: String) {}
        fun onPads() {}
    }

    /** Геймпад, найденный в /proc/bus/input/devices (виден и когда игра не запущена). */
    class Pad(val name: String, val path: String, val bus: String, val readable: Boolean, val err: String)

    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val REQ_CODE = 1001

    private lateinit var app: Application
    private val main = Handler(Looper.getMainLooper())
    val io = Executors.newSingleThreadExecutor()
    private val listeners = CopyOnWriteArraySet<Listener>()
    private val token = Binder()
    private var pendingReset = false

    @Volatile var service: IPrivilegedService? = null
    var state = State.NOT_RUNNING
        private set
    var fgPkg = ""; private set
    var fgAct = ""; private set
    var fgMethod = 0; private set
    var gamepadConnected = false; private set
    var gamepadName = ""; private set
    var gamepadCompat = false; private set
    var pads: List<Pad> = emptyList(); private set
    var stats: Stats? = null; private set
    var rulePkg = ""; private set
    var lastError = ""; private set
    var shizukuVersion = 0; private set
    var shizukuUid = -1; private set

    val isConnected: Boolean get() = service != null

    fun addListener(l: Listener) { listeners.add(l) }
    fun removeListener(l: Listener) { listeners.remove(l) }

    private inline fun emit(f: (Listener) -> Unit) {
        for (l in listeners) try { f(l) } catch (e: Throwable) { Logger.w("shizuku", "listener: ${e.message}") }
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener {
        main.post { Logger.i("shizuku", "binder получен"); refresh(); bind() }
    }
    private val binderDead = Shizuku.OnBinderDeadListener {
        main.post {
            Logger.w("shizuku", "binder умер")
            service = null
            gamepadConnected = false
            pads = emptyList()
            refresh()
        }
    }
    private val permResult = Shizuku.OnRequestPermissionResultListener { _, grant ->
        main.post {
            refresh()
            if (grant == PackageManager.PERMISSION_GRANTED) bind()
        }
    }

    fun init(a: Application) {
        app = a
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permResult)
        refresh()
    }

    fun isInstalled(): Boolean = try {
        app.packageManager.getPackageInfo(SHIZUKU_PKG, 0); true
    } catch (_: Throwable) { false }

    /** Пересчёт состояния (раздел 3: все состояния Shizuku). */
    fun refresh() {
        val s = try {
            when {
                !Shizuku.pingBinder() -> if (isInstalled()) State.NOT_RUNNING else State.NOT_INSTALLED
                Shizuku.isPreV11() -> State.PRE_V11
                Shizuku.getVersion() < 11 -> State.OLD_VERSION
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                    if (Shizuku.shouldShowRequestPermissionRationale()) State.DENIED else State.NEED_PERMISSION
                service != null -> State.CONNECTED
                state == State.BINDING -> State.BINDING
                else -> State.READY
            }
        } catch (e: Throwable) {
            State.NOT_RUNNING
        }
        if (Shizuku.pingBinder()) {
            try { shizukuVersion = Shizuku.getVersion(); shizukuUid = Shizuku.getUid() } catch (_: Throwable) { }
        }
        setState(s)
    }

    private fun setState(s: State) {
        if (s == state) return
        state = s
        Logger.i("shizuku", "состояние: $s")
        emit { it.onState(s) }
    }

    fun requestPermission() {
        try {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) Shizuku.requestPermission(REQ_CODE)
        } catch (e: Throwable) {
            Logger.e("shizuku", "requestPermission: ${e.message}")
        }
    }

    private fun userArgs() = Shizuku.UserServiceArgs(ComponentName(app.packageName, UserService::class.java.name))
        .daemon(false)
        .processNameSuffix("svc")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    fun bind() {
        if (service != null) return
        try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11() ||
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
            ) return
            if (state == State.BINDING) return
            setState(State.BINDING)
            Shizuku.bindUserService(userArgs(), conn)
        } catch (e: Throwable) {
            Logger.e("shizuku", "bindUserService: ${e.message}")
            lastError = e.message ?: "bind"
            state = State.READY
            refresh()
        }
    }

    fun unbind() {
        try {
            service?.unregisterClient()
        } catch (_: Throwable) { }
        try {
            Shizuku.unbindUserService(userArgs(), conn, true)
        } catch (_: Throwable) { }
        service = null
        refresh()
    }

    private val callback = object : IServiceCallback.Stub() {
        override fun onForegroundChanged(pkg: String, activity: String, method: Int) {
            main.post {
                fgPkg = pkg; fgAct = activity; fgMethod = method
                emit { it.onForeground(pkg, activity, method) }
            }
        }

        override fun onGamepadChanged(connected: Boolean, name: String, compatMode: Boolean) {
            main.post {
                gamepadConnected = connected; gamepadName = name; gamepadCompat = compatMode
                Logger.i("gamepad", (if (connected) "подключён: " else "отключён: ") + name)
                emit { it.onGamepad(connected, name, compatMode) }
            }
        }

        override fun onStats(
            p50us: Long, p95us: Long, p99us: Long, maxUs: Long, activePointers: Int,
            packets: Long, dropped: Long, injectErrors: Long, jitterUs: Long
        ) {
            main.post {
                val s = Stats(p50us, p95us, p99us, maxUs, activePointers, packets, dropped, injectErrors, jitterUs)
                stats = s
                emit { it.onStats(s) }
            }
        }

        override fun onError(message: String) {
            main.post {
                lastError = message
                Logger.e("svc", message)
                emit { it.onError(message) }
            }
        }

        override fun onSpecial(action: Int) {
            main.post { emit { it.onSpecial(action) } }
        }

        override fun onPointers(data: FloatArray) {
            main.post { emit { it.onPointers(data) } }
        }

        override fun onActiveBindings(mask: Long) {
            main.post { emit { it.onActive(mask) } }
        }

        override fun onDirections(data: FloatArray) {
            main.post { emit { it.onDirections(data) } }
        }

        override fun onRawEvents(data: IntArray) {
            main.post { emit { it.onRaw(data) } }
        }

        override fun onScreenChanged(resized: Boolean, width: Int, height: Int) {
            Settings.get(app).resizeActive = resized
            main.post { emit { it.onScreen(resized, width, height) } }
        }

        override fun onGamepadsDetected(json: String) {
            main.post {
                val list = ArrayList<Pad>()
                try {
                    val a = org.json.JSONArray(json)
                    for (i in 0 until a.length()) {
                        val o = a.getJSONObject(i)
                        list.add(Pad(o.optString("name"), o.optString("path"), o.optString("bus"), o.optBoolean("readable"), o.optString("err")))
                    }
                } catch (_: Throwable) { }
                if (list.map { it.name + it.path + it.readable } != pads.map { it.name + it.path + it.readable }) {
                    pads = list
                    if (list.isNotEmpty()) Logger.i("gamepad", "найден: " + list.joinToString { it.name + (if (it.readable) "" else " (нет доступа: ${it.err})") })
                    emit { it.onPads() }
                }
            }
        }

        override fun onRuleChanged(pkg: String) {
            main.post {
                rulePkg = pkg
                emit { it.onRule(pkg) }
            }
        }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val s = IPrivilegedService.Stub.asInterface(binder)
            service = s
            Logger.i("shizuku", "UserService подключён")
            io.execute {
                try {
                    s.registerClient(token, callback)
                    if (pendingReset) {
                        pendingReset = false
                        s.emergencyReset()
                        Settings.get(app).resizeActive = false
                    }
                    ProfileSync.pushAll(app)
                } catch (e: Throwable) {
                    Logger.e("shizuku", "registerClient: ${e.message}")
                }
            }
            main.post { setState(State.CONNECTED) }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            Logger.w("shizuku", "UserService отключён")
            service = null
            main.post { refresh() }
        }
    }

    /** Безопасный вызов в фоне (не блокирует UI). */
    fun async(block: (IPrivilegedService) -> Unit) {
        val s = service ?: return
        io.execute {
            try { block(s) } catch (e: Throwable) { Logger.w("shizuku", "вызов: ${e.message}") }
        }
    }

    /** Аварийный сброс экрана (кнопка, уведомление, плитка, ярлык, загрузка). */
    fun emergencyReset(ctx: Context) {
        val st = Settings.get(ctx)
        val s = service
        if (s != null) {
            io.execute {
                try { s.emergencyReset() } catch (e: Throwable) { Logger.e("reset", e.message ?: "") }
                st.resizeActive = false
            }
        } else {
            pendingReset = true
            Logger.w("reset", "Сервис не подключён — сброс будет выполнен при подключении")
            refresh()
            bind()
        }
    }

    fun call(cmd: String, done: (String) -> Unit) {
        val s = service
        if (s == null) { main.post { done("error: нет подключения") }; return }
        io.execute {
            val r = try { s.runCommand(cmd) } catch (e: Throwable) { "error: ${e.message}" }
            main.post { done(r) }
        }
    }

    fun hasPendingReset(): Boolean = pendingReset
    fun markPendingReset() { pendingReset = true }
}
