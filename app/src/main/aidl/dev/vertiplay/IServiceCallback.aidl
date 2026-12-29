package dev.vertiplay;

// Колбэк UserService -> приложение. Все вызовы односторонние (не блокируют сервис).
oneway interface IServiceCallback {
    // method: 0 — не определён, 1 — IActivityTaskManager, 2 — dumpsys
    void onForegroundChanged(String pkg, String activity, int method);
    void onGamepadChanged(boolean connected, String name, boolean compatMode);
    void onStats(long p50us, long p95us, long p99us, long maxUs, int activePointers,
                 long packets, long dropped, long injectErrors, long jitterUs);
    void onError(String message);
    // Действие SPECIAL (см. data.Special)
    void onSpecial(int action);
    // Активные касания: [id, x, y] * N (пиксели)
    void onPointers(in float[] data);
    // Битовая маска нажатых привязок текущей раскладки
    void onActiveBindings(long mask);
    // Сырые события монитора: [type, code, value, normMilli] * N
    void onRawEvents(in int[] data);
    void onScreenChanged(boolean resized, int width, int height);
    // Активное правило (пакет игры) или пустая строка
    void onRuleChanged(String pkg);
    // JSON-массив геймпадов, найденных в /proc/bus/input/devices (работает и когда игра не запущена)
    void onGamepadsDetected(String json);
    // тройки [номер привязки, x, y] — направления стиков и крестовин (для оверлея)
    void onDirections(in float[] data);
}
