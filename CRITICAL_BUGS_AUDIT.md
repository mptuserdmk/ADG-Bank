# Критические баги и проблемы деплоя ADG-Bank (Codebase Audit)

> Полный аудит кодовой базы, Docker-конфигурации, транзакционной логики, финансовых расчётов и безопасности перед выкаткой на production-сервер.

---

## 🔴 1. Блокеры Production-деплоя (Docker, Config, Discovery)

### 1.1. Отсутствие прав на выполнение у `mvnw` в `Dockerfile`
- **Файлы**: `Dockerfile:21, 36`, `mvnw` (git mode `100644`).
- **Суть**: В образе Linux (`eclipse-temurin:21-jdk-alpine`) файл `./mvnw` не имеет флага `+x`. Строка `RUN ./mvnw dependency:go-offline -B || true` молча глотает ошибку, а `RUN ./mvnw clean package ...` падает с `Permission denied`.
- **Фикс**: Добавить `RUN chmod +x mvnw` перед вызовом `./mvnw` (или использовать `sh ./mvnw`).

### 1.2. Конфликт регистра `defaultZone` vs `defaultzone` в Eureka
- **Файлы**:
  - `config-server/src/main/resources/config/application.yml:3-4`
  - `application.yml` всех сервисов (`user-service:26-27`, `account-service:26-27`, `transaction-service:26-27`, `pqc-vault-service:29-30`, `market-rate-service:12-13`, `api-gateway:116-117`)
  - `docker-compose.yml:96, 132, 161, 197, 235, 273`
- **Суть**: В YAML указан ключ `defaultZone` (camelCase), а переменная окружения `EUREKA_CLIENT_SERVICEURL_DEFAULTZONE` в Spring Boot нормализуется в нижний регистр (`defaultzone`). Внутри `EurekaClientConfigBean` остаются оба ключа, и сервис ищет именно `"defaultZone"` (case-sensitive), пытаясь стучаться на `http://localhost:8761/eureka/` вместо `http://eureka-server:8761/eureka/` внутри Docker-сети.
- **Фикс**: Использовать плейсхолдер `${EUREKA_CLIENT_SERVICEURL_DEFAULTZONE:http://localhost:8761/eureka/}` в YAML-конфигах.

### 1.3. Тихий откат на in-memory H2 и неверная переменная драйвера БД
- **Файлы**:
  - `docker-compose.yml:98, 163, 199, 237` (`SPRING_DATASOURCE_DRIVER`)
  - `user-service/src/main/resources/application.yml:8-20`
  - `account-service/src/main/resources/application.yml:8-20`
  - `transaction-service/src/main/resources/application.yml:8-20`
- **Суть**: В `docker-compose.yml` передаётся нестандартная переменная `SPRING_DATASOURCE_DRIVER` вместо `SPRING_DATASOURCE_DRIVER_CLASS_NAME`. Она работает только если подтянута из `config-server`, но при недоступности Config Server (`optional:configserver:...`) сервисы молча стартуют на эфемерной H2 в памяти вместо PostgreSQL.
- **Фикс**: Заменить на `SPRING_DATASOURCE_DRIVER_CLASS_NAME` в `docker-compose.yml`, добавить `${SPRING_DATASOURCE_*}` в локальные `application.yml`.

### 1.4. Жёстко зашитый пользователь `postgres` в healthcheck и init-скрипте
- **Файлы**: `docker-compose.yml:10-11, 19`, `docker/init-multi-db.sql:12, 15, 18, 21`.
- **Фикс**: Согласовать `POSTGRES_USER` в healthcheck (`pg_isready -U $${POSTGRES_USER:-postgres}`).

### 1.5. Отсутствие `frontend/` в `docker-compose.yml` и жёсткий CORS в `api-gateway`
- **Файлы**: `api-gateway/src/main/resources/application.yml:11-25`, `docker-compose.yml`.
- **Суть**: Разрешён только `http://localhost:5173`; нет `Dockerfile` для React-приложения.
- **Фикс**: Вынести `allowedOrigins` в переменную окружения, добавить `frontend/Dockerfile` и Nginx Reverse Proxy в Compose.

---

## 🔴 2. Критические баги транзакций, БД и OpenFeign / Circuit Breaker

### 2.1. Несовпадение полей DTO между `market-rate-service` и `common-dto`
- **Файлы**:
  - `market-rate-service/src/main/java/com/adgbank/marketrate/dto/ConversionResponse.java:10-18` (`from`, `to`, `amount`)
  - `common-dto/src/main/java/com/adgbank/common/dto/MarketConversionResponse.java:6-13` (`fromCurrency`, `toCurrency`, `originalAmount`)
  - Аналогично `ExchangeRateResponse.java:10-15` vs `MarketRateResponse.java:6-11`.
- **Суть**: При межсервисном вызове через `MarketRateClient` эти поля десериализуются как `null`.
- **Фикс**: Синхронизировать имена полей или аннотации `@JsonProperty` / перевести `market-rate-service` на DTO из `common-dto`.

### 2.2. Race condition (Lost Update / Double Spend) при обновлении баланса
- **Файлы**:
  - `account-service/src/main/java/com/adgbank/accountservice/entity/AccountEntity.java` (нет `@Version`)
  - `account-service/src/main/java/com/adgbank/accountservice/repository/AccountRepository.java` (нет `@Lock(LockModeType.PESSIMISTIC_WRITE)`)
  - `account-service/src/main/java/com/adgbank/accountservice/service/AccountService.java:101-159`
- **Суть**: Баланс проверяется и обновляется в памяти без блокировки строки в БД. Параллельные запросы на списание могут перезаписать баланс и увести счёт в минус.
- **Фикс**: Добавить пессимистическую блокировку `SELECT ... FOR UPDATE` (`@Lock(LockModeType.PESSIMISTIC_WRITE)`) или `@Version` + retry.

### 2.3. Гонка идемпотентности и удержание БД-коннекта во время HTTP-вызовов
- **Файлы**: `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:67-197`.
- **Суть**:
  1. При отсутствии `X-Idempotency-Key` генерируется случайный UUID (идемпотентность отключается).
  2. Проверка `findByIdempotencyKey` до HTTP-вызовов без блокировки позволяет двум параллельным запросам с одним ключом дважды списать деньги до того, как сработает `UNIQUE` constraint при сохранении.
  3. `@Transactional` держит соединение HikariCP/PostgreSQL открытым на время до 5 синхронных Feign-запросов.

### 2.4. Circuit Breaker глотает бизнес-ошибки 4xx и «отравляет» ключ идемпотентности
- **Файлы**:
  - `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:68, 202-222`
  - `transaction-service/src/main/resources/application.yml:29-40`
- **Суть**: Нет `ignoreExceptions` для `IllegalArgumentException` и клиентских `FeignException` (400/403/404). Любая ошибка валидации запускает `executeTransferFallback`, возвращает `202 Accepted (PENDING_FALLBACK)` и сохраняет в БД запись с захардкоженной валютой `"RUB"`, блокируя повторный запрос с тем же `X-Idempotency-Key`. Также нет воркера для допроведения `PENDING_FALLBACK` и не обрабатывается сбой компенсирующего возврата (Saga reversal).

### 2.5. Таймаут 1000ms у Gateway CircuitBreaker по умолчанию
- **Файлы**: `config-server/src/main/resources/config/api-gateway.yml:33-83`, `api-gateway/src/main/resources/application.yml:32-77`.
- **Суть**: Для `gatewayCircuitBreaker` не задан `resilience4j.timelimiter`. Реактивный дефолт — 1 секунда, что может преждевременно сбрасывать запросы перевода/подписи PQC в `/fallback/*` (503).

---

## 🟠 3. Финансовые расчёты и точность (Precision Bugs)

### 3.1. Потеря ~2.14% при конвертации `RUB -> BTC`
- **Файл**: `market-rate-service/src/main/java/com/adgbank/marketrate/service/MarketRateServiceImpl.java:57, 73-74`.
- **Суть**: Промежуточный курс `sourcePriceInUsd / targetPriceInUsd` округляется до `RATE_SCALE = 8`. Для `RUB -> BTC` (`0.0105 / 68500 = 0.00000015328...`) курс обрезается до `0.00000015`, теряя ~2.14% суммы.
- **Фикс**: Хранить/считать промежуточный кросс-курс с высокой точностью (`scale = 18`), округлять только итоговую сумму в целевой валюте.

### 3.2. Усечение `USDT` до 2 знаков и нулевые микро-переводы
- **Файлы**: `AccountEntity.java:53-54`, `TransactionEntity.java:83-84`, `MarketRateServiceImpl.java:105-107`.
- **Суть**: 8 знаков после запятой применяются только к `"BTC"`, а `"USDT"` обрезается до 2 знаков (`FIAT_SCALE`). При конвертации малых сумм (например, `0.40 RUB -> USD`) сумма обнуляется до `0.00` после списания исходного счёта.

### 3.3. Порядок вызова сеттеров в Entity
- **Файлы**: `AccountEntity.java:97-99`, `TransactionEntity.java:136-138, 152-154`.
- **Суть**: `setBalance` / `setAmount` вызывают `scaleAmount(..., this.currency)` сразу при сеттинге; если `currency` ещё `null`, BTC-сумма округляется до 2 знаков. Также отсутствует `@PreUpdate`.

---

## 🔒 4. Проблемы безопасности (Security & Auth)

1. **IDOR и прямой доступ к бизнес-сервисам в обход Gateway**:
   - `docker-compose.yml:103, 134, 168, 204, 242` публикует порты `8081–8085` наружу (`ports:`). На самих сервисах (`account-service`, `transaction-service`, `pqc-vault-service`) нет Spring Security и проверки принадлежности счёта пользователю (`X-User-Id` не проверяется).
   - `user-service/.../SecurityConfig.java:28-36` открывает `/api/users/**` без авторизации (утечка списка всех пользователей).
2. **`AuthenticationFilter` в Gateway**:
   - Не подключён в локальном `api-gateway/src/main/resources/application.yml`.
   - Не очищает клиентские заголовки `X-User-Id` / `X-User-Name` на открытых эндпоинтах (возможен спуфинг заголовков).
3. **Захардкоженные секреты**:
   - `JWT_SECRET` и `VAULT_MASTER_KEY` имеют дефолтные строки в коде/YAML и не заданы в `docker-compose.yml`.
   - `postgres/postgres` в `docker-compose.yml`.
4. **PQC Vault fail-open и подмена `publicKey`**:
   - При недоступности `pqc-vault-service` счёт создаётся с `pqcKeyId = null`, а списание проходит без проверки подписи (`AccountService.java:122`).
   - В `PqcVaultServiceImpl.java:96-106`, если в `VerifyRequest` передан `publicKey`, `keyId` игнорируется.
5. **Открытые Actuator, H2-консоль и утечка внутренних ошибок**:
   - `spring.h2.console.enabled: true` в локальных конфигах.
   - `/actuator/**` открыт без авторизации с `show-details: always`.
   - `TransactionService` `GlobalExceptionHandler.java:64` возвращает клиенту сырые тексты `FeignException`.
