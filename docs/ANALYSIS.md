# FlowKey — глубокий анализ проекта

Версия кода: `0.1.0-beta` (коммит `03c4d33`)
Дата анализа: 16.12.2026
Объём кода: ~600 строк Kotlin, 4 XML-раскладки, 5 экранов/лейаутов.

---

## 0. Краткий вердикт

Проект — **работающий прототип IME**, а не бета-версия для пользователей.
Сборка проходит, клавиатура устанавливается, включается в системе и вводит текст.
Но несколько ключевых механик либо не работают, либо работают нестабильно, а часть
заявленных в `CONCEPT.md`/`README.md` функций отсутствует.

| Блок | Состояние |
|---|---|
| Сборка (локально + CI) | ✅ работает, но **не воспроизводима** (см. §5.1) |
| Ввод текста RU/EN | ✅ работает |
| Символы, эмодзи, Enter, Backspace | ✅ работает |
| Shift / Caps Lock | ❌ сломан (поведение зависит от времени) |
| Высота клавиатуры | ❌ настройка не применяется вообще |
| Тёмная тема | ⚠️ фон меняется, клавиши/иконки — нет |
| Подсказки | ⚠️ технически есть, практически бесполезны (70 слов) |
| Буфер обмена | ⚠️ вставляет последнее, выбрать нельзя, очистить нельзя |
| Автокоррекция, автозаглавные, голос, цифровой ряд | ❌ отсутствуют (заявлены) |
| Приватность | ⚠️ заявлена, но `allowBackup=true` + нет режима паролей |
| Тесты | ❌ отсутствуют полностью |

**Оценка готовности:** ~35% от честной беты. До состояния «можно давать людям»
нужно 3–5 дней работы по P0/P1 из §7.

---

## 1. Что реально работает

- `FlowKeyImeService` корректно зарегистрирован в `AndroidManifest.xml`, включается
  в системных настройках, показывается как метод ввода (`method.xml` валиден).
- Ввод латиницы/кириллицы: коды в `qwerty_ru.xml` / `qwerty_en.xml` заданы верно
  (нижний регистр Unicode), верхний регистр получается через `Character.toUpperCase`.
- Символьные панели `?123` и `=<` работают, включая `₽`, `€`, `©`, `™`.
- Backspace с автоповтором (`isRepeatable="true"` + встроенный repeat в `KeyboardView`).
- Enter с учётом `imeOptions` (`performEditorAction`) и fallback на `KEYCODE_ENTER`.
- Двойной пробел → «. » (популярное поведение, реализовано верно).
- Звук/вибрация переключаются и применяются «на лету» (читаются из prefs при каждом нажатии).
- Экран онбординга корректно определяет три состояния: не включена / включена / активна.
- Приложение не запрашивает `INTERNET` — это сильная сторона, соответствует позиционированию.

---

## 2. Критические дефекты (P0)

### 2.1. Shift / Caps Lock сломан — поведение зависит от времени

`FlowKeyImeService.kt:266-282`, `:333-360`

```kotlin
private fun handleShift() {
    val now = System.currentTimeMillis()
    if (now - lastShiftTime < 350) isCaps = true   // двойной тап = caps
    else isCaps = !isCaps                          // одинарный = «одноразовый» shift
    ...
}

private fun isCapsLockMode(): Boolean =
    isCaps && (System.currentTimeMillis() - lastShiftTime < 350)
```

`isCaps` смешивает два разных состояния — «shift на одну букву» и «caps lock».
Различить их пытаются по времени между нажатием Shift и нажатием буквы:

- Одинарный Shift + быстрый набор (< 350 мс) → **все буквы заглавные**, как при caps lock.
- Одинарный Shift + пауза > 350 мс → Shift снимается **после первой же буквы**.
- Caps Lock (двойной тап) → **сам выключается**, если между буквами пауза > 350 мс.
- `isCapsLockMode()` возвращает `true` только 350 мс после нажатия Shift, то есть
  по смыслу не «режим caps lock», а «недавно жали shift». Функция не используется по назначению.

Плюс мёртвый код в `commitText` (`:333-346`) — три ветки `if` с пустыми телами и
комментариями, которые ничего не делают.

**Правильно:** явный конечный автомат.

```kotlin
private enum class ShiftState { OFF, ONCE, LOCKED }
private var shift = ShiftState.OFF
private var lastShiftTapAt = 0L

private fun onShiftPressed() {
    val now = SystemClock.uptimeMillis()
    shift = when {
        shift == ShiftState.LOCKED -> ShiftState.OFF
        now - lastShiftTapAt < 300 -> ShiftState.LOCKED
        else -> ShiftState.ONCE
    }
    lastShiftTapAt = now
    keyboardView.isShifted = shift != ShiftState.OFF
    keyboardView.invalidateAllKeys()
}

// в commitText, после вставки буквы:
if (shift == ShiftState.ONCE) {
    shift = ShiftState.OFF
    keyboardView.isShifted = false
    keyboardView.invalidateAllKeys()
}
```

Никакого времени между нажатием Shift и буквой быть не должно.

### 2.2. Клавиатура пересоздаётся из XML на каждое нажатие Shift и на каждую букву

`FlowKeyImeService.kt:277`, `:351`

```kotlin
val shifted = Keyboard(this, if (isRu) R.xml.qwerty_ru else R.xml.qwerty_en)
```

`Keyboard(context, xmlResId)` — это парсинг XML + создание всех `Key` объектов.
Вызывается **на каждое нажатие Shift** и **на каждую заглавную букву** (в `commitText`).
Последствия:

1. Микро-фризы при печати заглавными (парсинг на UI-потоке).
2. **Обрезается правый край клавиатуры.** `KeyboardView.onSizeChanged()` вызывает
   `keyboard.resize(w, h)`, который подгоняет ширину клавиш под экран. Новый экземпляр
   `Keyboard` создаётся при неизменном размере View → `onSizeChanged` не вызывается →
   клавиши остаются «сырыми» (11 × 9.09% + 10 промежутков по 2dp > ширины экрана).
3. Кэш (`ruKeyboard`, `enKeyboard`) и то, что реально показано, расходятся: после
   `showMainKeyboard()` возвращается старая unshifted-версия.

**Правильно:** вообще не пересоздавать `Keyboard`. `KeyboardView.isShifted` уже
перерисовывает подписи в верхнем регистре — в AOSP это делает `adjustCase()`
(`KeyboardView.java:596-601`): при `isShifted` и длине подписи < 3 символа буква
переводится в upper case. Достаточно `keyboardView.isShifted = ...; invalidateAllKeys()`.

### 2.3. Настройка высоты клавиатуры не работает (no-op)

`FlowKeyImeService.kt:122-132`

```kotlin
for (key in kb.keys) { key.height = dp(heightDp) }
```

Проверено по исходникам AOSP (SDK sources, `android/inputmethodservice/Keyboard.java`,
`KeyboardView.java`):

- `KeyboardView.onMeasure()` считает высоту как `mKeyboard.getHeight() + padding`
  (`KeyboardView.java:606-616`).
- `Keyboard.getHeight()` возвращает `mTotalHeight` (`Keyboard.java:713-715`), который
  вычисляется **один раз при загрузке** из `android:keyHeight` и больше не пересчитывается.
- `Keyboard.resize()` честно признаёт: `// TODO: This does not adjust the vertical
  placement according to the new size.` (`Keyboard.java:661-663`).

То есть изменение `key.height` после загрузки не влияет ни на измерение, ни на
позиционирование клавиш по вертикали. Пользователь двигает ползунок — ничего не происходит.

**Правильно (быстро):** три варианта XML-раскладки с разным `android:keyHeight`
(либо один шаблон + подстановка высоты при генерации), выбирать по настройке.

**Правильно (чисто):** подкласс с масштабированием:

```kotlin
class FlowKeyKeyboard(ctx: Context, xml: Int, private val scale: Float) : Keyboard(ctx, xml) {
    init {
        for (k in keys) {
            k.height = (k.height * scale).toInt()
            k.y = (k.y * scale).toInt()
        }
    }
    override fun getHeight(): Int = (super.getHeight() * scale).toInt()
}
```

### 2.4. Тёмная тема неполная: клавиши и иконки остаются светлыми

`FlowKeyImeService.kt:138-150`, `keyboard_view.xml:99-109`, `drawable/key_bg.xml`

- `key_bg.xml` жёстко задаёт белый фон клавиши и светлую рамку — в тёмной теме
  клавиши остаются белыми.
- `keyTextColor` у `KeyboardView` читается **один раз** из атрибутов в конструкторе
  (`KeyboardView.java:309-311`); публичного сеттера нет — именно поэтому прошлая
  попытка `setKeyTextColor()` не скомпилировалась.
- `suggestion2` (средняя подсказка) всегда красится в `@color/accent` и в `applyTheme()`
  не перекрашивается.
- `clipboardBtn`, `settingsBtn` и все эмодзи — `TextView` без `textColor` → в тёмной
  теме получают цвет темы (тёмный) на тёмном фоне → **практически невидимы**.
- `key_preview.xml` жёстко `@color/key_text_light` → превью клавиши светлое.
- Разделители в строке подсказок — `#33000000` (чёрный) → на тёмном фоне исчезают.

**Правильно:** `KeyboardView` берёт стиль из атрибута темы `android:keyboardViewStyle`
(`KeyboardView.java:264-266`). Значит:

1. Убрать `android:keyBackground` и `android:keyTextColor` из лейаута (явные атрибуты
   перебивают стиль).
2. Завести два стиля (`KeyboardView.Light` / `KeyboardView.Dark`) и два оверлея темы
   с `<item name="android:keyboardViewStyle">…</item>`.
3. Инфлейтить лейаут через `ContextThemeWrapper(this, if (dark) R.style.ThemeOverlay_FlowKey_Dark …)`.
4. Остальные элементы (иконки, эмодзи, превью) красить программно из одной палитры.

### 2.5. `applySuggestion()` может удалить чужой текст

`FlowKeyImeService.kt:370-380`

```kotlin
if (word.isNotEmpty()) ic.deleteSurroundingText(word.length, 0)
```

`currentWord` — собственный буфер, который рассинхронизируется с реальным текстом:
не реализован `onUpdateSelection`, не учитываются изменения текста приложением
(автокапитализация поля, автокоррекция самого приложения), перемещение курсора,
выделение, вставка из другого места. Если буфер «врёт», удаляется **N символов перед
курсором, не являющихся набранным словом** — это потеря пользовательского текста.

Дополнительно: `currentWord.append(text.lowercase())` — при не-1:1 lowercase
(например, турецкая `İ`) длина меняется, и удаление снова бьёт мимо.

**Правильно:** composing text, а не «удалить N символов».

```kotlin
// набор: не commitText, а setComposingText
ic.setComposingText(word, 1)

// принятие подсказки: замена composing-региона целиком
ic.commitText(suggestion + " ", 1)
word.clear()

// сброс при любом внешнем изменении
override fun onUpdateSelection(...) {
    word.clear()
    updateSuggestions()
}
```

### 2.6. Свайп по пробелу ломает внутреннее состояние `KeyboardView`

`FlowKeyImeService.kt:176-204`, `:214-224`

- `setOnTouchListener` возвращает `true` на `ACTION_UP` (когда был свайп), но `false`
  на `ACTION_DOWN`. `KeyboardView` получает DOWN и **не получает UP** →
  `mCurrentKeyIndex`, `mRepeatKeyIndex`, `mDownTime` не сбрасываются: залипшая
  подсветка клавиши, возможные «фантомные» повторы.
- `keyAt()` ищет клавишу по координатам, но `KeyboardView` в это время ведёт свою
  логику (смена текущей клавиши при MOVE, `mAbortKey`) — два независимых состояния.
- `moveCursor()` отправляет **только `ACTION_DOWN`** без `ACTION_UP`:

```kotlin
ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
```

Многие приложения такое событие игнорируют или трактуют как удержание клавиши.

**Правильно:** не вмешиваться в `onTouchEvent` снаружи, а:
- либо наследовать `KeyboardView` и обрабатывать свайп внутри `onTouchEvent`,
  корректно вызывая `super` и сбрасывая состояние;
- либо (проще) использовать `onKey` + `swipeLeft/swipeRight` (уже есть пустые
  колбэки `swipeLeft`/`swipeRight`), а курсор двигать через `ic.setSelection`
  от `getTextBeforeCursor`.

### 2.7. Буфер обмена: нет выбора, нет очистки, история утекает в бэкап

`FlowKeyImeService.kt:382-399`, `SettingsStore.kt:28-42`, `AndroidManifest.xml:7`

- Кнопка 📋 вставляет **последний** элемент истории. Выбрать из истории нельзя —
  UI для этого отсутствует, хотя в концепции «буфер обмена: последние скопированные
  фрагменты».
- История пополняется только когда она пуста и в системном буфере что-то есть.
  Дальше она не обновляется — «история» из одного элемента.
- Нет функции очистки — пользователь не может стереть сохранённые фрагменты.
- Разделитель `\u0001`: если в тексте он встретится, запись «распилится». Размер
  элемента не ограничен (можно записать мегабайт в SharedPreferences).
- `android:allowBackup="true"` + отсутствие `dataExtractionRules` → **содержимое
  буфера и настройки уходят в Google-бэкап**. Это прямо противоречит заявлению
  «приватность по умолчанию» из `CONCEPT.md`.

**Правильно:** `allowBackup="false"` (или `dataExtractionRules` с исключением prefs),
попап-панель истории (PopupWindow/RecyclerView) с «вставить / удалить / очистить всё»,
хранение в отдельном файле с лимитом на элемент.

### 2.8. Нет режима паролей и «инкогнито»

`FlowKeyImeService.kt:87-95` — `onStartInput` не анализирует `EditorInfo` вообще.

Сейчас подсказки и кнопка буфера работают **в том числе в полях паролей**. То есть:
- в историю/подсказки может попасть фрагмент пароля;
- в поле пароля можно случайно вставить содержимое буфера;
- игнорируется `IME_FLAG_NO_PERSONALIZED_LEARNING` — прямой сигнал «не учиться на этом поле».

**Правильно:**

```kotlin
val noLearning = (attribute?.imeOptions ?: 0) and
        EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
val isPassword = (attribute?.inputType ?: 0) and
        InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_PASSWORD
if (noLearning || isPassword) {
    suggestionBar.visibility = View.GONE
    clipboardBtn.visibility = View.GONE
    currentWord.clear()
}
```

---

## 3. Функциональные пробелы относительно заявленного

| Заявлено в CONCEPT/README | Фактически |
|---|---|
| Автокоррекция опечаток | ❌ нет |
| Автозаглавные после точки | ❌ нет (нет `getCursorCapsMode`) |
| Предсказание следующего слова | ❌ нет (пустой префикс → пустой список) |
| Частотный словарь | ❌ 70 слов, без частот и ранжирования |
| Долгое нажатие → альтернативные символы | ❌ нет (`keyHint`/popup не используются) |
| Голосовой ввод (кнопка микрофона) | ❌ нет (есть только неиспользуемая строка `voice_not_available`) |
| Строка цифр (настройка) | ❌ нет |
| 2–3 цветовых акцента | ❌ нет |
| Удаление свайпом по backspace | ❌ нет |
| Переключение языка через подтипы | ❌ `method.xml` объявляет RU/EN подтипы, но IME их игнорирует |
| Настройка «подсказки вкл/выкл» | ❌ строка `suggestions_label` есть, переключателя нет |
| Свайп по пробелу → курсор | ⚠️ есть, но нестабильно (§2.6) |
| Буфер: «последние фрагменты» | ⚠️ фактически один фрагмент (§2.7) |

Отдельно: в `CONCEPT.md` §6 описаны пакеты `keyboard/`, `suggestions/`, `clipboard/`,
`settings/` — в коде их нет (`ime/`, `data/`, `ui/`). Там же «target API 34», в
`build.gradle.kts` — `targetSdk 33`. Документация расходится с кодом.

### UX-проблема: на основной раскладке нет запятой

`qwerty_ru.xml:50-57`, `qwerty_en.xml:45-52` — нижний ряд:
`?123 | 🌐 | 😊 | пробел | . | ↵`. Запятая доступна только через `?123`.
Для русского текста запятая — один из самых частых символов; в Яндекс Клавиатуре
она стоит в нижнем ряду. Это заметная ежедневная боль.

---

## 4. Архитектура и качество кода

### 4.1. Монолитный сервис

`FlowKeyImeService.kt` (458 строк) одновременно: жизненный цикл IME, рендер темы,
состояние раскладки, буфер слова, подсказки, буфер обмена, звук/вибрация, обработка
касаний. Нет ни одного выделенного класса, кроме `Dictionary` и `SettingsStore`.

Предлагаемая структура:

```
ime/
  FlowKeyImeService.kt      — только InputMethodService + делегирование
  InputState.kt             — shift/layout/word buffer (чистая логика, тестируемая)
  KeyboardLayouts.kt        — id раскладок, кастомные коды клавиш
suggest/
  SuggestionEngine.kt       — интерфейс (подсказки, автокоррекция, next-word)
  LocalDictionary.kt        — ассет + trie + частоты
  UserWordStore.kt          — обучение на своих словах (локально, opt-in)
clipboard/
  ClipboardRepository.kt    — история, лимиты, очистка
settings/
  SettingsRepository.kt     — DataStore + Flow, слушатель изменений
feedback/
  FeedbackPlayer.kt         — звук/вибрация с учётом системных настроек
theme/
  KeyboardTheme.kt          — палитра, применение к клавишам и панелям
ui/
  KeyboardRootView.kt       — кастомный рендер клавиш (вместо deprecated KeyboardView)
```

`InputState` (shift, текущее слово, раскладка) можно покрыть unit-тестами без Android —
это сразу закрывает §2.1 и §2.5 от регрессий.

### 4.2. Мёртвый код и «магические числа»

- `commitText:333-346` — три пустые ветки.
- `isSymbols`, `isSymbolsMore` (`:46-47`) — выставляются, нигде не читаются.
- `isCapsLockMode()` (`:360`) — не реализует то, что означает имя.
- Коды `-2`, `-10`, `-11`, `-100`, `-101` разбросаны по коду и XML. Нужны константы:
  `object KeyCode { const val LANG = -100; const val EMOJI = -101; const val SYMBOLS_MORE = -11; ... }`
- `heightMode` 0/1/2 — магические числа в двух Activity; нужен `enum class Height`.
- `lateinit` + `this::keyboardView.isInitialized` (`:91`) — лучше nullable + ранний `return`.

### 4.3. Отсутствие тестов и линта в CI

Нет ни `src/test`, ни `src/androidTest`. Для IME это критично: логика ввода
(shift, удаление, подсказки) ломается незаметно. Минимум:
- unit: `ShiftState`, `word buffer`, `SuggestionEngine` (JUnit + Robolectric при нужде);
- instrumentation: запуск IME и ввод строки в `EditText`;
- `lintDebug` как обязательный шаг CI.

### 4.4. Локализация

Строки интерфейса в `strings.xml` только на русском; в лейаутах есть **захардкоженный
русский текст** (`"Тест ввода"` в `activity_main.xml:62`). При этом приложение
позиционируется как RU/EN. Нужны `values/` (en как default) + `values-ru/`,
либо наоборот, но без хардкода в XML.

### 4.5. `KeyboardView` устарел

`android.inputmethodservice.KeyboardView` deprecated с API 29, но функционален.
Для беты это допустимый компромисс, но он блокирует: кастомную отрисовку, gesture
typing, нормальную анимацию, тёмную тему без хаков. Стратегически — свой `View`
с отрисовкой клавиш (и тогда §2.2–2.4 решаются естественно).

---

## 5. Сборка, CI, репозиторий

### 5.1. Сборка не воспроизводима

- README предлагает `JAVA_HOME=C:\Program Files\Android\Android Studio\jbr` — сейчас
  это **JDK 25**, и сборка падает (`IllegalArgumentException: 25.0.4` в
  `JavaVersion.parse`). Инструкция гарантированно не работает на чистой машине.
- Фактически сборка шла на временном JDK 17 в `%TEMP%\opencode\jdk17`, который
  **уже удалён** — то есть сейчас локальная сборка не запустится вообще.
- Рабочий JDK 17 есть здесь: `C:\Users\hokke\.gradle\jdks\eclipse_adoptium-17-amd64-windows.2`
  (его скачал сам Gradle).

**Правильно:** зафиксировать toolchain в Gradle, чтобы версия JDK не зависела от машины:

```kotlin
// app/build.gradle.kts
kotlin { jvmToolchain(17) }
```

и добавить в `gradle.properties`:
```properties
org.gradle.java.installations.auto-download=true
```

Тогда Gradle сам возьмёт/скачает JDK 17, а Android Studio JBR 25 перестанет ломать сборку.

### 5.2. Путь проекта с кириллицей и пробелом

`D:\проекты ИИ\FlowKey-Android-Keyboard` — из-за этого в `gradle.properties` появился
`android.overridePathCheck=true`, а по ходу работы уже были проблемы с AAPT2.
AGP прямо предупреждает, что такой путь «most likely cause the build to fail on Windows».
Ломается не только сборка: NDK/CMake, некоторые линтеры, внешние тулзы, CI-скрипты.

**Рекомендация:** перенести репозиторий в ASCII-путь (`D:\dev\FlowKey`) и убрать
`overridePathCheck`. Git-история при этом сохраняется (достаточно переместить папку).

### 5.3. Устаревшие SDK и зависимости

`app/build.gradle.kts:8-13` — `compileSdk 33`, `targetSdk 33`.
Google Play с 2025 требует `targetSdk 35+`; в 2026 — 36. Для публикации это блокер.

Также:
- AGP 8.2.2 / Kotlin 1.9.22 — старые; для `compileSdk 35` нужен AGP 8.6+ (лучше 8.7+/Kotlin 2.x).
- Зависимости `recyclerview` и `constraintlayout` не используются вообще.
- `viewBinding = true`, но ни один binding не применяется — лишняя генерация
  (и именно она давала warning про deprecated API).
- `isMinifyEnabled = false`, нет release-подписи, `versionCode = 1`.
- Нет version catalog (`gradle/libs.versions.toml`).

### 5.4. CI

`.github/workflows/android-build.yml` работает, но:

- Версии actions устарели: сейчас доступны `actions/checkout@v7`,
  `actions/setup-java@v6`, `actions/upload-artifact@v7` (проверено через GitHub API
  16.12.2026). `android-actions/setup-android@v4` — актуальна.
- Нет `permissions: contents: read` (токен по умолчанию может быть write).
- Нет `concurrency` — старые сборки не отменяются, минуты тратятся.
- Нет `timeout-minutes`.
- Нет проверки целостности wrapper (`gradle/actions/wrapper-validation`).
- Нет `lint` и тестов — CI проверяет только «компилируется».
- Нет `assembleRelease`, нет подписи, нет публикации APK в Release.
- Артефакт называется `FlowKey-debug-apk`, retention по умолчанию.

### 5.5. Гигиена репозитория

- `build_error.txt`, `build_error2.txt` лежат в рабочей папке (в git не попали — ок,
  но стоит удалить).
- Нет `LICENSE` (публичный репозиторий без лицензии = «все права защищены»,
  что противоречит идее открытого проекта).
- Нет `.editorconfig`, нет шаблонов issue/PR, нет скриншотов в README.
- `local.properties` в `.gitignore` — правильно.

---

## 6. UX и доступность

- **Тач-таргеты < 48dp:** кнопки 📋/⚙ — 36×32dp, строка подсказок 40dp, эмодзи ~30dp.
  По гайдлайнам Android минимум 48dp.
- **Нет ripple/нажатия** на кнопках строки подсказок — нет обратной связи.
- **Нет превью альтернативных символов** и вообще long-press (`onKeyLongPress` не реализован).
- **Shift визуально неотличим** от обычной клавиши: состояние видно только по регистру
  букв; нужна заливка/иконка (⇧ / ⇪ / подсветка).
- **Эмодзи-панель:** 20 штук, без категорий, без «недавних», без поиска.
- **Настройки не применяются на лету:** `applyTheme()` вызывается только из
  `onCreateInputView`/`onStartInput`; включили тёмную тему — клавиатура останется
  светлой до переключения поля. Нужен `OnSharedPreferenceChangeListener` в сервисе.
- **Нет ландшафтного режима:** не переопределён `onEvaluateFullscreenMode()` —
  в ландшафте IME может уйти в fullscreen-extract и показать системную панель вместо
  клавиатуры.
- **Нет `onFinishInputView`** — состояние (открытая панель эмодзи, буфер слова)
  переносится между полями.
- **Нет настроек силы вибрации/длительности** (в концепции «лёгкая/средняя»),
  звук игнорирует системный переключатель звуков нажатия.
- **Нет кнопки «очистить буфер обмена»**, нет политики конфиденциальности,
  нет экрана «О приложении».
- **Доступность:** `KeyboardView` — кастомный View без виртуальной структуры,
  TalkBack не сможет работать с клавишами. Для IME это ожидаемо, но стоит
  хотя бы объявить `contentDescription` для панелей.

---

## 7. План изменений по приоритетам

### P0 — «чтобы не врало и не теряло текст» (1–2 дня)

1. Конечный автомат Shift/Caps (§2.1) + удалить пересоздание `Keyboard` (§2.2).
2. Убрать мёртвый код в `commitText`.
3. Рабочая высота клавиатуры (§2.3) — подкласс `Keyboard` с масштабом.
4. Полная тёмная тема (§2.4) — стили `keyboardViewStyle` + палитра.
5. Подсказки через composing text + `onUpdateSelection` (§2.5).
6. Свайп по пробелу без поломки состояния; `moveCursor` с DOWN+UP (§2.6).
7. Буфер: `allowBackup=false`, лимит размера, очистка (§2.7).
8. Отключение подсказок/буфера в паролях и при `NO_PERSONALIZED_LEARNING` (§2.8).
9. README: правильный JDK 17 + `jvmToolchain(17)` (§5.1).

### P1 — «чтобы было удобно» (2–3 дня)

10. Запятая в нижнем ряду; авто-заглавные через `getCursorCapsMode`.
11. Настройки на лету (слушатель prefs) + переключатель «подсказки».
12. Панель истории буфера (выбор/удаление/очистка).
13. `onEvaluateFullscreenMode() = false`, `onFinishInputView`, сброс состояния.
14. `values-en` + убрать хардкод из лейаутов.
15. Тач-таргеты 48dp, ripple, визуальное состояние Shift.
16. CI: lint + unit-тесты, свежие actions, permissions/concurrency/timeout.

### P2 — «чтобы было похоже на Яндекс» (1–2 недели)

17. Реальный словарь: ассет с 20–50 тыс. слов + частоты, trie, ранжирование,
    next-word prediction, обучение на словах пользователя (локально, с opt-in).
18. Автокоррекция (расстояние Дамерау–Левенштейна ≤ 2 + частоты).
19. Long-press альтернативные символы, цифровой ряд (опция).
20. Эмодзи: категории, недавние, поиск.
21. Подтипы RU/EN через `onCurrentInputMethodSubtypeChanged`.
22. Тесты: unit на состояние ввода + instrumentation на IME.
23. `targetSdk 35`, AGP 8.7+, Kotlin 2.x, version catalog, release-подпись.

### P3 — «архитектура и рост» (месяц+)

24. Свой `KeyboardRootView` вместо deprecated `KeyboardView`.
25. Gesture typing (свайп-ввод) — своя модель или оффлайн-библиотека.
26. Система тем/скинов, паки эмодзи/стикеров.
27. Голосовой ввод через системный `RecognizerIntent`/`VoiceInteractionService`.
28. Бэкап/экспорт настроек, политика конфиденциальности, релизный пайплайн.

---

## 8. Быстрые победы (можно сделать за один вечер)

- [ ] Заменить `handleShift`/`commitText` на автомат `ShiftState` (−40 строк, +корректность).
- [ ] Удалить `Keyboard(this, …)` из `handleShift` и `commitText`.
- [ ] Добавить `,` в нижний ряд RU/EN (сдвинув ширины).
- [ ] `android:allowBackup="false"` + `android:dataExtractionRules`.
- [ ] `kotlin { jvmToolchain(17) }` + исправить README.
- [ ] `applyTheme`: покрасить `suggestion2`, `clipboardBtn`, `settingsBtn`, эмодзи.
- [ ] Скрывать подсказки/буфер в полях паролей.
- [ ] `onUpdateSelection` → сброс `currentWord`.
- [ ] Удалить `isSymbols`, `isSymbolsMore`, `isCapsLockMode`, пустые ветки.
- [ ] Удалить `recyclerview`, `constraintlayout`, `viewBinding` (или начать использовать).
- [ ] CI: `checkout@v7`, `setup-java@v6`, `upload-artifact@v7`, `lintDebug`.
- [ ] Удалить `build_error*.txt`.

---

## 9. Итог

Сильные стороны: аккуратный минимализм, отсутствие сетевых разрешений, честная
локальная работа, рабочий IME-каркас и понятная структура ресурсов.

Главные риски: логика ввода построена на эвристиках (время, длина буфера), которые
ломаются в реальном использовании; часть настроек — «мёртвые» переключатели;
заявленная приватность не подкреплена конфигурацией (`allowBackup`); нет тестов,
поэтому регрессии будут незаметны.

Порядок действий: сначала P0 (корректность и отсутствие потери текста), затем P1
(удобство и честность настроек), затем P2 (словарь и автокоррекция — то, за что
клавиатуру вообще держат). Архитектурный рефакторинг (P3) имеет смысл начинать
после появления тестов, иначе он сам станет источником регрессий.
