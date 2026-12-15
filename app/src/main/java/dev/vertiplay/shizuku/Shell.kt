package dev.vertiplay.shizuku

/** Запуск команд в процессе UserService (uid shell). Не для горячего пути. */
object Shell {
    class Result(val code: Int, val out: String) {
        val ok: Boolean get() = code == 0
    }

    fun run(cmd: String, timeoutMs: Long = 5000): Result {
        return try {
            val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            val sb = StringBuilder()
            val t = Thread {
                try {
                    p.inputStream.bufferedReader().use { r ->
                        val buf = CharArray(2048)
                        while (true) {
                            val n = r.read(buf)
                            if (n < 0) break
                            synchronized(sb) { sb.append(buf, 0, n) }
                        }
                    }
                } catch (_: Exception) {
                    // поток закрыт
                }
            }
            t.start()
            t.join(timeoutMs)
            if (t.isAlive) {
                p.destroy()
                t.join(300)
                Result(-1, synchronized(sb) { sb.toString() } + "\n[timeout]")
            } else {
                Result(p.waitFor(), synchronized(sb) { sb.toString() })
            }
        } catch (e: Exception) {
            Result(-2, e.toString())
        }
    }
}
