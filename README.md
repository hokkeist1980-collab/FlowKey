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
Требования: Android SDK, **JDK 17** (обязательно; JDK 21+ / Android Studio JBR 25 не подходят для этой версии Gradle).

```powershell
# Укажите путь к установленному JDK 17
$env:JAVA_HOME="C:\Users\<user>\.gradle\jdks\eclipse_adoptium-17-amd64-windows.2"
# или любой другой JDK 17
.\gradlew.bat :app:assembleDebug
```

> Примечание: проект фиксирует toolchain на JDK 17 (`kotlin.jvmToolchain(17)`), но локальный Gradle daemon всё равно должен запускаться на совместимом JDK.

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Установка на эмулятор/устройство
```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

После установки: откройте приложение FlowKey и включите клавиатуру в системных настройках.
