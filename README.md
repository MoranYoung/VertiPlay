# VertiPlay

Вертикальный гейминг на телефоне с Bluetooth-геймпадом (GameSir Taco и любой HID-геймпад):

1. **Уменьшает экран снизу вверх** (`wm size`) только для выбранных игр, чтобы контроллер не закрывал нижнюю часть экрана.
2. **Маппит кнопки и стики геймпада в мультитач-касания** (чтение `/dev/input/eventN` → `injectInputEvent`), в вертикальной и горизонтальной ориентации.
3. Работает через **Shizuku** (процесс `shell`, uid 2000). Без root, **без интернета, без аналитики**.

> Нет разрешения INTERNET, нет сетевых библиотек, нет Firebase/Play Services, нет QUERY_ALL_PACKAGES.
> `allowBackup="false"`, данные только в приватном каталоге приложения.

## Использование

1. **Главная** → подключите Shizuku (маппер запускается автоматически). Проверьте геймпад на вкладке **Геймпад**.
2. **Приложения** → «Добавить игру». Создастся стартовый пресет «Вертикаль» (шаблон GameSir Taco).
3. Откройте игру в списке → пресет → отрегулируйте **обрезку снизу** (px / % / мм), либо используйте мастер **«Настройка вертикали»** (двигаете линию «верх контроллера»).
4. Раскладка: **«Править на экране»** (поверх игры) или список привязок. Кнопка **«Нажми кнопку»** назначает кнопку/ось геймпада.
5. В игре: плавающая кнопка. Тап — быстрая панель (ползунок высоты экрана, видимость кнопок, пресеты, пауза, правка, возврат в VertiPlay, аварийный сброс). Двойной тап — пауза. Долгое нажатие — скрыть на 5 минут.

Размер экрана применяется при выходе игры на передний план и возвращается при выходе (задержка возврата настраивается, по умолчанию 400 мс).
**Смена размера пересоздаёт активити игры** — применяйте размер до запуска игры, живой ползунок — только для тонкой настройки.

## Аварийный сброс экрана

Размер экрана меняется для всей системы. Если он «застрял»:

* кнопка «Аварийный сброс экрана» на главном экране, в уведомлении, в плавающей панели;
* плитка быстрых настроек «Сброс экрана»; ярлык приложения «Сброс экрана»;
* автоматически: при смерти процесса приложения (dead-man switch в UserService), при перезагрузке (`BOOT_COMPLETED`);
* с компьютера:

```
adb shell wm size reset && adb shell wm density reset
```

## Архитектура

* **Процесс приложения**: UI, оверлеи, профили, `VertiPlayService`.
* **Shizuku UserService** (`dev.vertiplay.shizuku.UserService`, uid shell): чтение evdev, маппинг, инжекция MotionEvent, `wm size`, определение foreground (listener `ITaskStackListener` через Binder-прокси + запрос `getFocusedRootTaskInfo`, запасной `dumpsys`), `linkToDeath` на клиента.
* Горячая цепочка `poll/read → маппинг → MotionEvent → injectInputEvent` — в одном потоке с приоритетом `URGENT_DISPLAY`, без аллокаций, один MOVE на `SYN_REPORT`. Задержка измеряется гистограммой (p50/p95/p99/max).
* Связь: AIDL `IPrivilegedService` / `IServiceCallback`.

```
app/src/main/java/dev/vertiplay/
  ui/        MainActivity, Dashboard/Apps/Diagnostics/Settings, AppPresets, PresetEditor, Wizard, Log, MultiTouch, VerticalWizard, About
  overlay/   FloatingButton, QuickPanel, ButtonsOverlayView, TouchVisualizer, LayoutEditorView, OverlayController
  service/   VertiPlayService, QsTiles, BootReceiver, Actions, ProfileSync, DisplayUtil
  shizuku/   ShizukuManager, UserService, ForegroundWatcher, DisplayController, InputReader, InputDevices, TouchInjector, Hidden, Shell
  mapper/    Codes, Bindings (LayoutData), MapperEngine, Capture
  data/      Models, Preset, Templates, Settings, JsonStore, Migrations
  diag/      Logger, LatencyStats, Report, SelfTest
```


## Лицензии

Shizuku API / provider (MIT), LSPosed HiddenApiBypass (Apache-2.0), AndroidX и Material Components (Apache-2.0).
