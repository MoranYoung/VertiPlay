package dev.vertiplay;

import dev.vertiplay.IServiceCallback;

// Интерфейс привилегированного процесса (Shizuku UserService, uid shell).
interface IPrivilegedService {
    // Обязательный метод Shizuku (код транзакции фиксирован)
    void destroy() = 16777114;

    int getVersion() = 1;
    int getUid() = 2;
    int getPid() = 3;

    // Регистрация клиента: token — для dead-man switch (linkToDeath)
    void registerClient(IBinder token, IServiceCallback cb) = 4;
    void unregisterClient() = 5;

    // Правила: JSON-массив {pkg, cut, landCut, comp, dnd, preset}
    void setWatchRules(String rulesJson, int debounceMs) = 6;
    void setScreenState(int rotation, int width, int height) = 7;
    void setMapperPaused(boolean paused) = 8;
    void setSafeMode(boolean safe) = 9;
    void setSelectedDevice(String path) = 10;
    void setMonitor(boolean on, boolean suppressMapping) = 11;
    void setVisualizer(boolean on) = 12;

    String listInputDevices() = 13;
    String getDisplayInfo() = 14;
    String getDiagnostics() = 15;

    boolean applyScreenCut(int cutPx, boolean compDensity) = 16;
    void restoreScreen() = 17;
    void emergencyReset() = 18;

    // Команда из белого списка (wm/settings/appops/pm grant/am start/input keyevent/dumpsys activity)
    String runCommand(String cmd) = 19;
    void injectTap(float nx, float ny, int durationMs) = 20;

    // Экран включён/выключен: при выключении правила (размер экрана, маппер) снимаются
    void setInteractive(boolean on) = 21;

    // true — пока маппер активен, геймпад захватывается эксклюзивно (EVIOCGRAB): система не получает те же нажатия
    void setBlockSystemInput(boolean block) = 22;
}
