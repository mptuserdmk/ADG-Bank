# План реализации Web-фронтенда на Spring (`web-portal-service`)

> **Цель**: Создать полноценный десктопный Web-интерфейс банка на стеке **Spring Boot + Thymeleaf** (микросервис `web-portal-service`), сохранив при этом текущий React-клиент (`frontend/`) в качестве мобильной версии приложения.
> **Дизайн-ориентир**: Взять за основу дизайн учебного проекта `faza-light-study` (референс из истории Codex) в сочетании с инженерными стандартами скиллов `.agents/skills/frontend-design` и `.agents/skills/frontend-design-direction` (Refined Minimal, чёткая типографика, единая система CSS-токенов, без AI-slop).

---

## 1. Архитектурная концепция (Web + Mobile)

- **Desktop Web (`web-portal-service`, порт `8086`)**:
  - Новый Spring Boot микросервис в корневом `pom.xml`.
  - Регистрируется в `eureka-server` (`:8761`) и получает настройки от `config-server` (`:8888`).
  - Взаимодействует с доменными сервисами (`user-service`, `account-service`, `transaction-service`, `market-rate-service`, `pqc-vault-service`) через **Spring Cloud OpenFeign** и балансировку `lb://...`.
  - Использует **Thymeleaf** для серверного рендеринга (SSR) + **HTMX** (или лёгкий Vanilla JS) для динамического обновления балансов, курсов и таблиц без перезагрузки страницы.
- **Mobile App (`frontend/`, React + Vite + Nginx)**:
  - Текущее приложение в обёртке смартфона (`DesktopShell.tsx`) остаётся без изменений функционала и деплоится как мобильная версия (например, на маршрут `/m/` или поддомен `m.domain.ru`).
  - В шапке Web-версии размещается удобный переключатель «Мобильная версия».

---

## 2. Поэтапный план реализации

### Этап 1. Инициализация микросервиса `web-portal-service`
1. Добавить модуль `<module>web-portal-service</module>` в корневой `pom.xml`.
2. Создать `web-portal-service/pom.xml` с зависимостями:
   - `spring-boot-starter-web`
   - `spring-boot-starter-thymeleaf`
   - `spring-cloud-starter-openfeign`
   - `spring-cloud-starter-netflix-eureka-client`
   - `spring-cloud-starter-config`
   - `spring-boot-starter-actuator`
   - `com.adgbank:common-dto`
3. Настроить `application.yml` (порт `8086`, Thymeleaf cache для prod/dev, Eureka, Config Server).
4. Добавить маршруты в `api-gateway` и сервис в `docker-compose.yml` + `Dockerfile`.

### Этап 2. Дизайн-система и UI-каркас (на базе `faza-light-study` + `frontend-design`)
1. Создать `src/main/resources/static/css/tokens.css` и `main.css`:
   - Зафиксировать палитру, типографику, отступы, радиусы и акценты из референса `faza-light-study`.
   - Использовать `tabular-nums` для всех денежных сумм, курсов и идентификаторов.
   - Исключить анти-паттерны (никаких случайных градиентов, эмодзи вместо SVG-иконок, «резиновых» теней).
2. Создать базовый макет `templates/layout/base.html`:
   - Адаптивный десктопный сайдбар навигации (*Обзор*, *Счета*, *Переводы*, *Обмен валют*, *Аналитика*, *PQC-аудит*).
   - Верхняя панель: поиск, статус подключения к сервисам, профиль клиента, ссылка на мобильную версию.
   - Единые фрагменты UI для состояний: `Loading` (скелетоны), `Empty`, `Error`, `Success`, `Partial` (Circuit Breaker fallback).

### Этап 3. Интеграция Feign-клиентов и сессионной авторизации
1. Создать Feign-клиенты внутри `web-portal-service`:
   - `UserClient` (`lb://user-service`)
   - `AccountClient` (`lb://account-service`)
   - `TransactionClient` (`lb://transaction-service`)
   - `MarketRateClient` (`lb://market-rate-service`)
   - `PqcVaultClient` (`lb://pqc-vault-service`)
2. Реализовать аутентификацию (`/login`, `/register`, `/logout`):
   - Хранение JWT-токена и профиля пользователя в `HttpSession` на стороне `web-portal-service`.
   - Перехватчик `HandlerInterceptor` для защиты приватных страниц и автоматического проброса `Authorization: Bearer <token>` в Feign-запросы.

### Этап 4. Реализация основных банковских экранов
1. **Дашборд (`/dashboard`)**:
   - Сводный баланс по всем счетам с пересчётом в базовую валюту.
   - Карточки активных счетов + форма мгновенного открытия нового счёта (`POST /api/accounts`).
   - Таблица последних операций с фильтрацией и детальными статусами (`SUCCESS`, `PENDING_FALLBACK`).
2. **Переводы (`/transfers`)**:
   - Вкладки: *Между своими счетами* и *Внешний перевод по номеру счёта*.
   - Генерация `X-Idempotency-Key` (UUIDv4) на сервере для защиты от дублей.
   - Явная обработка ответа `202 ACCEPTED` (`PENDING_FALLBACK`) при разомкнутом Circuit Breaker с информативным баннером для пользователя.
3. **Обмен валют (`/exchange`)**:
   - Живой расчёт курса через `market-rate-service` (`/api/v1/rates/convert`) с помощью HTMX-запроса.
   - Последовательное/атомарное создание целевого счёта при его отсутствии и проведение обмена.
4. **Аналитика и PQC-безопасность (`/analytics`, `/security`)**:
   - Распределение расходов по категориям на базе реальной истории транзакций.
   - Просмотр постквантовых подписей CRYSTALS-Dilithium3 из `pqc-vault-service` с возможностью живой проверки валидности подписи (`POST /api/v1/vault/verify`).

### Этап 5. Контейнеризация, Reverse Proxy и проверка на сервере
1. Добавить сборку `web-portal-service` и `frontend/` (мобильной версии) в `docker-compose.yml`.
2. Настроить единый Nginx Reverse Proxy (на домене с HTTPS Let's Encrypt):
   - `/` ➔ `web-portal-service:8086`
   - `/m/` ➔ `adg-mobile-frontend:80`
   - `/api/` и `/swagger-ui.html` ➔ `api-gateway:8080`
3. Провести сквозную проверку на сервере: регистрация, открытие счёта, перевод, обмен, проверка Circuit Breaker и мобильной версии.

---

## 🎨 Принятая дизайн-система: Refined Minimal (Mercury Fintech Style)

Согласно локальным скиллам `.agents/skills/frontend-design` и `minimal-ui-patterns.md`:
- **Эстетика**: Mercury / Linear — светлый, воздушный, банковский премиум-интерфейс с высокой читаемостью чисел и таблиц.
- **Палитра (CSS-токены в `tokens.css`)**:
  - Поверхности: `--surface: #F8FAFC`, `--surface-1: #FFFFFF`, `--surface-2: #F1F5F9`
  - Текст: `--ink: #0F172A`, `--ink-muted: #475569`, `--ink-subtle: #94A3B8`
  - Границы: `--hairline: #E2E8F0`, `--hairline-strong: #CBD5E1`
  - Акцент (<10% площади): `--accent: #0F766E` (глубокий банковский изумрудно-синий), `--accent-soft: #CCFBF1`
  - Семантика: `--good: #15803D`, `--warn: #B45309`, `--bad: #B91C1C`
- **Типографика**: `Inter` для интерфейса, `JetBrains Mono` + `font-variant-numeric: tabular-nums` для балансов, курсов, номеров счетов и хэшей Dilithium3.
- **Строгие ограничения**: без фиолетовых градиентов, без `backdrop-blur` на карточках, без эмодзи вместо SVG-иконок.
