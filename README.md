# FlowKey (Android Keyboard) — Beta

Бета-версия Android-клавиатуры с привычным RU/EN функционалом (ориентир по UX: Яндекс Клавиатура), с упором на локальную работу и приватность.

## Что есть в бете
- RU (ЙЦУКЕН) / EN (QWERTY) раскладки
- Переключение языка, регистр, Caps Lock
- Символы и дополнительная символьная панель
- Строка подсказок (локальный словарь)
- Панель эмодзи (базовая)
- Буфер обмена (локальная история)
- Звук и виброотклик
- Светлая/тёмная тема, настройка высоты
- Экран включения клавиатуры и тестовое поле

## Сборка
Требования: Android SDK, JDK 17 (подойдёт JBR от Android Studio).

```powershell
$env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :app:assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Установка на эмулятор/устройство
```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

После установки: откройте приложение FlowKey и включите клавиатуру в системных настройках.
