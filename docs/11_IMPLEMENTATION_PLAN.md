# 11 — План реализации и статус

Обновляется Archi по мере выполнения. Текущее состояние и точка продолжения: [`docs/STATUS.md`](STATUS.md) (актуальный статус — §2/§3 docs/00 и §1.1 docs/10; сверка docs↔код — [`docs/reviews/DOCS_ALIGNMENT.md`](reviews/DOCS_ALIGNMENT.md), D2 2026-12-22). Доска Kanban: `potsy`
(`hermes kanban --board potsy list`).

## Цели поставки

1. **M0 — фундамент (эта сессия):** репозиторий + GitHub `potslab/Potsy-Project`, README/AGENTS,
   docs 00–11, план; прошивка для кубика и zhengchen собирается и готова к прошивке; Android
   приложение собирается (`assembleDemoDebug`) и запускается с полным интерактивным UI на
   демо-бэкенде; артефакты опубликованы (APK + firmware merged.bin) в GitHub Release.
2. **M1 — реальные движки (следующий агент):** BLE-клиент к прошивке, локальные STT/TTS/LLM
   (sherpa-onnx GigaAM-v4/Piper, LiteRT-LM), OpenAI-compatible, Vault SAF + индексация,
   фоновый capture, звонки SIP (Режим A) и CallScreening (Режим B), инструменты агента и MCP.
3. **M2 — продукт:** фоновые сценарии, секретарь, расписания, OTA прошивки, оптимизация
   батареи, релизная подпись, Play-подобные проверки.

## Работы M0

| # | Работа | Исполнитель | Результат / гейт |
|---|---|---|---|
| 0.1 | Скелет репозитория, README, AGENTS, .gitignore, GitHub repo, ветка main | Archi | push в `potslab/Potsy-Project` |
| 0.2 | `docs/01`, `docs/02`, `docs/08`, `docs/11` | Archi | файлы в репо |
| 0.3 | `docs/03`–`07`, `09`, `10` (черновики по спекам) | Pifiya | 8 файлов, согласованы с 01/02/08 |
| 0.4 | Android: Gradle multi-module, `:core:model`, `:core:common`, `:core:contracts`, `:core:security`, `:core:database` (Room + схема + тест миграции), `:core:mock`, `:app` каркас + Hilt + flavors, `assembleDemoDebug` зелёный | Kodi | APK, схема Room JSON, unit-тест |
| 0.5 | Android: `:core:designsystem` (токены, аватар из частиц 7 состояний + AGSL/Canvas, NeonReactiveBorder, GlassCard, MorphingCommandDock, SpatialDeck, haptics) | Kodi | модуль компилируется, Preview/демо-экран |
| 0.6 | Android: 8 feature-модулей + SpatialShell + навигация + все экраны на mock-данных | Kodi | `assembleDemoDebug` + `testDemoDebugUnitTest` зелёные |
| 0.7 | Android: реальные системные точки звонков (CallScreeningService, CallLog/Contacts, WorkManager-расписание, permissions) и секретарь-UI | Kodi | манифест-компоненты, unit-тесты, сборка |
| 0.8 | Прошивка: форк CoPots → Potsy Link (GATT, кадры, кнопки, экраны, офлайн-демо) для обеих плат | Tesla | `pio run -e xiaozhi-cube-154` и `-e zhengchen-154` SUCCESS, merged.bin, host-тесты |
| 0.9 | Проверка на эмуляторе: запуск APK, скриншоты ключевых экранов | Archi/Kodi | скриншоты в `release/screenshots/` |
| 0.10 | Сверка docs↔код, финальные правки docs 03–10 | Pifiya | нет расхождений; отчёт `docs/reviews/DOCS_ALIGNMENT.md` (D2, 2026-12-22) — выполнен; дефекты кода D-1..D-3 зафиксированы |
| 0.11 | Независимое ревью: сборки, тесты, соответствие спеке, качество | Linus | вердикт OK/REWORK |
| 0.12 | Релиз `v0.1.0-alpha` на GitHub с APK + merged-образами + SHA256SUMS | Archi | release-ассеты, ссылки |
| 0.13 | Итоговая сводка пользователю | Archi | отчёт с фактами |

## Риски и меры

| Риск | Мера |
|---|---|
| Hilt/AGP 9 несовместимость | Использовать проверенный стек AGP 9.1.1 + Kotlin 2.2.10 + Gradle 9.3.1; при конфликте Hilt — KAPT или Hilt 2.59.x + KSP, зафиксировать в `libs.versions.toml` |
| Тяжёлый Compose-код > контекст воркера | Разбить на этапы 0.4→0.5→0.6, каждая задача с зелёным гейтом; код в репо, а не в отчёте |
| Прошивка zhengchen: BT выключен в базе, порт cophone только для кубика | Включить NimBLE в `sdkconfig.defaults`/`boards/zhengchen-154`, снять гейт `CONFIG_HG_BOARD_XIAOZHI_CUBE_154`, проверить RAM/Flash (16 МБ / 8 МБ PSRAM на обеих) |
| Размер app-слота (2 МБ) | Следить за `tools/check_size.py`/выводом pio; при необходимости ужать UI-ассеты/шрифты |
| Компонент-менеджер ESP-IDF без сети | `managed_components` можно скопировать из локального дерева CoPots (не в git) |
| Долгая асинхронная работа воркеров | Задачи с `--max-runtime`, последовательные зависимости, контроль через `kanban show`/`tail` |
| Расхождение docs↔код | Отдельный проход сверки (Pifiya) + ревью Linus перед релизом |

## Критерии приёмки M0

- `cd android && ./gradlew assembleDemoDebug` → `BUILD SUCCESSFUL`; APK в
  `android/app/build/outputs/apk/demo/debug/`.
- `cd android && ./gradlew testDemoDebugUnitTest` → зелёный (минимум: Room-схема/миграция,
  мапперы, оркестратор-mock, парсер BLE-кадров).
- Эмулятор/устройство: приложение запускается, доступны все 5 пространств, аватар
  анимируется и реагирует на симулятор аудио, все экраны интерактивны.
- `cd firmware/sdk/firmware/esp32 && pio run -e xiaozhi-cube-154` и `-e zhengchen-154` → SUCCESS;
  merged-образы лежат в `release/firmware/`, sha256 совпадают с отчётом.
- `docs/` содержит 00–11, все ссылки на пути/классы/UUID актуальны.
- GitHub `potslab/Potsy-Project` синхронизирован, релиз `v0.1.0-alpha` содержит APK и образы.

## Что остаётся на M1 (второй агент)

См. `docs/10_BACKEND_AGENT_TASKLIST.md` и `docs/00_OVERVIEW_AND_HANDOFF.md`: подключение
production-реализаций контрактов без изменения UI, реальный BLE-клиент, движки STT/TTS/LLM,
SIP-мост и секретарь, фоновые сервисы, OTA.
