# Происхождение и сторонние компоненты

Совместимая Android-реализация написана на Kotlin/Java. C#/.NET сервер JacRed не компилируется в APK; его исходники изучены для HTTP-контрактов и формата FileDB.

- JacRed upstream: https://github.com/jacred-fdb/jacred , commit `5680a312546f002fa5afba6f81b918f17f4dc721`. Лицензия upstream AGPL-3.0 скопирована в licenses/JacRed-upstream-AGPL-3.0.txt и assets/licenses APK для прозрачности происхождения. Полная серверная копия не входит в архив мобильных исходников. Исследование: docs/UPSTREAM.md.
- AndroidX Activity/Core/Lifecycle и AndroidX Test — Apache License 2.0; Kotlin — Apache License 2.0. Версии закреплены Gradle-файлами.
- Android platform SQLite/FTS и JsonReader используются через системные API. Нативные бинарники SQLite или видеодекодеры не поставляются отдельно.
- Zstandard: официальный Android AAR zstd-jni 1.5.7-7, JNI BSD-2-Clause и Zstandard BSD license. Бинарник закреплён в engine/libs; первичный URL и проверенные хеши — licenses/ZSTD-SOURCE.txt. Лицензии включены в исходники и APK. Четыре ABI, PT_LOAD alignment 16384. Версия 1.6.0-1 была рассмотрена, но требует compileSdk 37; в выпуск не входит.
- Gradle wrapper — Gradle, Apache License 2.0.

Собственные общие подходы настройки Android/передачи ссылок взяты из нашего Neon Player. Код Plllay, mpvRx, Mpv-infinity и OneHub в этот проект не переносился. Приложение не является официальным выпуском авторов сервера JacRed. Архив исходников соответствующего мобильного выпуска находится рядом с APK; он не включает локальные ключи, кеши сборки и данные пользователя.
