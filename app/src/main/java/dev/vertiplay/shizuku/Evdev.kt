package dev.vertiplay.shizuku

import java.io.FileDescriptor
import java.lang.reflect.InvocationTargetException

/** Операции с evdev, недоступные через публичный API (без NDK). */
object Evdev {
    /** _IOW('E', 0x90, int) */
    private const val EVIOCGRAB = 0x40044590

    /**
     * Эксклюзивный захват устройства (EVIOCGRAB): пока дескриптор открыт, события получает только
     * наш процесс. Система (InputReader в system_server) и игра их не видят, поэтому «B» на геймпаде
     * больше не превращается в системное «Назад».
     *
     * Захват снимается закрытием дескриптора. libcore всегда передаёт ядру ненулевой указатель,
     * так что снять его через ioctl(0) нельзя — для снятия сессию нужно переоткрыть.
     *
     * Возвращает null при успехе, иначе текст ошибки.
     */
    fun grab(fd: FileDescriptor): String? {
        return try {
            val os = Class.forName("libcore.io.Libcore").getField("os").get(null)
            val iface = Class.forName("libcore.io.Os")
            var last = "ioctlInt не найден"
            for (m in iface.methods) {
                if (m.name != "ioctlInt") continue
                try {
                    when (m.parameterTypes.size) {
                        // новые версии Android: ioctlInt(fd, cmd), внутри передаётся указатель на int
                        2 -> m.invoke(os, fd, EVIOCGRAB)
                        // Android 11–13: ioctlInt(fd, cmd, Int32Ref)
                        3 -> {
                            val ref = m.parameterTypes[2].getConstructor(Int::class.javaPrimitiveType).newInstance(1)
                            m.invoke(os, fd, EVIOCGRAB, ref)
                        }
                        else -> continue
                    }
                    return null
                } catch (e: Throwable) {
                    val c = (e as? InvocationTargetException)?.targetException ?: e
                    last = "${c.javaClass.simpleName}: ${c.message}"
                }
            }
            Hidden.note("Os.ioctlInt(EVIOCGRAB)")
            last
        } catch (e: Throwable) {
            Hidden.note("Os.ioctlInt(EVIOCGRAB)")
            "${e.javaClass.simpleName}: ${e.message}"
        }
    }
}
