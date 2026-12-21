# Отчёт о восстановлении проекта из текстовых исходников

## Статус исходников из трёх переданных файлов
Все 53 файла из `oprygram_project_info`, `oprygram_server` и `oprygram_app` были восстановлены полностью без потерь и обрезаний:
- `oprygram_project_info`: 13 файлов
- `oprygram_server`: 22 файла
- `oprygram_app`: 18 файлов

## Файлы, отсутствовавшие в текстовых дампах (и способ восстановления)
1. **`server/Dockerfile`** — упоминался в `docker-compose.yml` (`dockerfile: server/Dockerfile`) и `.github/workflows/server.yml`, но отсутствовал в текстовых файлах.
   - **Восстановление**: воссоздан многоэтапный Dockerfile (`gradle:8.9-jdk17` → `gradle :server:installDist -PserverOnly` → `eclipse-temurin:17-jre-jammy`).
2. **`.gitignore`** — упоминался в `README.md`, но отсутствовал в дампе.
   - **Восстановление**: воссоздан стандартный `.gitignore` для Gradle, Android, `.env`, `*.jks`, `server-data/`.
3. **`gradle/wrapper/gradle-wrapper.jar` (бинарный файл)** и **`gradlew` / `gradlew.bat`** — отсутствовали в дампе (CI использует `gradle/actions/setup-gradle@v4` и команду `gradle`).
   - **Восстановление**: добавлен `gradle/wrapper/gradle-wrapper.properties` (Gradle 8.9). При необходимости запуска через `./gradlew` локально выполните один раз:
     ```bash
     gradle wrapper --gradle-version 8.9
     ```
