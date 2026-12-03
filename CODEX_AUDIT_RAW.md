# ADG-Bank technical audit

**Snapshot** `3759c5a` · **Audit date** 2026-12-03 · **Disposition** Block deployment with real funds or customer data.

The review covers the Spring Boot and Spring Cloud reactor, Docker Compose, Config Server and Eureka, PostgreSQL and H2, Gateway and JWT, monetary posting and recovery, the market-rate and PQC vault services, and the React client. References are repository-relative and point to the audited snapshot.

The immediate release blockers are authorization and exposed trust material (SEC-01–SEC-06, SEC-11), non-atomic or duplicate monetary posting (FIN-01–FIN-03), the primary container build and database defaults (INF-01–INF-02), and browser flows that can share a customer session, submit an incorrect recipient or debit funds without a durable purchase (FE-01, FE-02, FE-04).

| Severity | Meaning |
|---|---|
| CRITICAL | Release blocker with potential unauthorized access, direct monetary loss or creation, unrecoverable accounting inconsistency, or failure of the primary deployment path. |
| HIGH | Material security, correctness or operational defect requiring remediation before production. |
| MEDIUM | Bounded defect or verification gap requiring a tracked fix. |

## Deployment and configuration

### INF-01 · CRITICAL · The shared Docker build executes a non-executable Maven wrapper

- **Evidence** `Dockerfile:7–9,20–21,34–36` copies and executes `./mvnw` without setting its executable bit. Git records `mvnw` as mode `100644`. The first execution masks its error, while the package step fails on a clean Linux/Git-context build that preserves the mode.
- **Fix** Commit the executable bit or set it during COPY, remove the error suppression, and run a clean Linux image build for all services in CI.

### INF-02 · CRITICAL · PostgreSQL publishes a shared superuser and credential overrides break startup

- **Evidence** `docker-compose.yml:9–19,95–101,160–166,196–202,234–240` publishes port 5432, offers DB bootstrap overrides and hard-codes all four application connections to the default administrator account. `docker/init-multi-db.sql:6–21` provisions databases and grants rights to a fixed role.
- **Impact** A reachable host port exposes the database to a known default credential. Changing the bootstrap user/password can prevent provisioning or service logins. Existing volumes retain their initialized roles and databases.
- **Fix** Keep PostgreSQL internal, create distinct least-privilege app roles from provisioned secrets, separate migration privileges, and implement an explicit provisioning and credential-rotation procedure for existing volumes.

### INF-03 · HIGH · The PostgreSQL readiness probe can pass before databases accept application connections

- **Evidence** `docker-compose.yml:13–19,42–46,104–110,169–175,205–213,243–251` uses a local socket probe for the maintenance database, then releases startup dependencies. The official image uses a socket-only temporary server during first-volume initialization. `docker/init-multi-db.sql:6–21` provisions four databases during that stage.
- **Fix** Probe the permanent server over loopback TCP and verify target databases and application connectivity through a dedicated provisioning and readiness check. [Official PostgreSQL image entrypoint](https://github.com/docker-library/postgres/blob/master/docker-entrypoint.sh)

### INF-04 · HIGH · Deployed database profiles can use volatile H2 and schema updates are unmanaged

- **Evidence** H2 in-memory is configured in `user-service/src/main/resources/application.yml:7–21`, `account-service/src/main/resources/application.yml:7–21`, `transaction-service/src/main/resources/application.yml:7–21` and `pqc-vault-service/src/main/resources/application.yml:11–21`. Central settings repeat the fallback at `config-server/src/main/resources/config/user-service.yml:5–13`, `config-server/src/main/resources/config/account-service.yml:5–13`, `config-server/src/main/resources/config/transaction-service.yml:5–13` and `config-server/src/main/resources/config/pqc-vault-service.yml:9–17`. These settings use Hibernate `ddl-auto: update`; `docker/init-multi-db.sql:6–21` provisions databases without migrating schemas.
- **Impact** A deployment missing explicit database settings can accept writes into transient storage. Automatic DDL lacks versioned, reproducible upgrades and can diverge between H2 and PostgreSQL.
- **Fix** Confine H2 and its console to development/test profiles. Require PostgreSQL settings in the deployment profile, migrate with versioned scripts and validate schemas at startup.

### INF-05 · HIGH · Config Server loads the shared client file as its own application settings

- **Evidence** `config-server/src/main/resources/application.yml:9–19` selects `classpath:/config` for the native repository and intends to expose health/info. Spring Boot also scans this directory for local config. A local Spring Boot 3.3.5 binding check with the checked-in resources resolved the actuator exposure and always-on details from `config-server/src/main/resources/config/application.yml:8–15`. Compose publishes the port at `docker-compose.yml:40–41`.
- **Fix** Move the native repository to a directory outside Boot's default config search path. Assert effective server and client management exposure in boot tests and restrict private endpoints.

### INF-06 · MEDIUM · Startup, health and scaling assumptions fit a single development stack

- **Evidence** `docker-compose.yml:29–46` gates the filesystem Config Server on PostgreSQL, `docker-compose.yml:262–284` uses a generic Gateway health probe and optional configuration, and fixed container names and published ports at `docker-compose.yml:7–14,35–41,192–204,230–242,268–275` constrain parallel instances. `eureka-server/src/main/resources/application.yml:10–19` runs as a standalone registry with self-preservation disabled.
- **Fix** Decouple the control plane from DB startup, require central configuration for deployed clients and test readiness for required dependencies. Keep a single-instance development profile and use deliberate scaling, ingress and registry settings for a production deployment.

### INF-07 · MEDIUM · Local startup can kill unrelated processes and reports dispatch as readiness

- **Evidence** `start-services.ps1:10–25,45–54` force-stops PIDs found by port and starts services using fixed waits. `stop-services.ps1:6–15` also stops by port. `README.md:82–88` lists JDK 17 among valid runtimes, while `pom.xml:21–23` compiles for Java 21.
- **Fix** Track and verify owned PIDs, check bounded readiness before declaring startup success, and document/enforce Java 21 or a compatible newer build JDK.

### INF-08 · MEDIUM · Smoke checks omit authentication and fail to enforce financial assertions

- **Evidence** `verify-system.ps1:12–25,32–45,48–94` sends protected requests without a bearer token and prints final balances without asserting them. The filter requires a bearer at `api-gateway/src/main/java/com/adgbank/apigateway/filter/AuthenticationFilter.java:56–71`. `Dockerfile:34–36` packages with tests skipped, and this snapshot contains no tracked CI workflow.
- **Fix** Add authenticated smoke checks against disposable PostgreSQL with exact balance and posting assertions. Gate promotion on reactor tests, clean image builds and authenticated deployment checks.

### INF-09 · MEDIUM · The PostgreSQL driver falls within published affected version ranges

- **Evidence** `pom.xml:25,61–65` pins pgJDBC 42.7.4. The vendor identifies affected conditions including large writes with GSS encryption. The supplied JDBC configuration does not require GSS. [pgJDBC advisories](https://jdbc.postgresql.org/security/)
- **Fix** Update to a supported patched version and verify the actual JDBC connection properties against applicable vendor advisories. Include resolved transitive dependencies in release scanning.

## Gateway, authentication and service security

### SEC-01 · CRITICAL · Gateway authentication disappears when the optional Config Server import fails

- **Evidence** `api-gateway/src/main/resources/application.yml:5–8,26–77` and `docker-compose.yml:271–273` allow startup without Config Server. The local banking routes omit `AuthenticationFilter`, while the remote definitions add it at `config-server/src/main/resources/config/api-gateway.yml:25–83`.
- **Impact** During a configuration outage or standalone startup, the gateway can forward customer and banking requests without authenticating the caller.
- **Fix** Enforce deny-by-default authentication independently of remote route loading. Require deployed config and verify protected routes fail closed when it is unavailable.

### SEC-02 · CRITICAL · Published service ports bypass Gateway authentication

- **Evidence** `docker-compose.yml:102–103,167–168,203–204,241–242` publishes Vault, User, Account and Transaction ports. `user-service/src/main/java/com/adgbank/userservice/config/SecurityConfig.java:27–37` permits `/api/users/**`. Banking controllers accept no authenticated principal at `account-service/src/main/java/com/adgbank/accountservice/controller/AccountController.java:27–65` and `transaction-service/src/main/java/com/adgbank/transactionservice/controller/TransactionController.java:27–54`.
- **Impact** Any client that can reach the published ports can skip the Gateway policy. The same issue exists for unauthorized workloads with internal network access.
- **Fix** Remove direct host publication for application services. Enforce authenticated workload identity and end-user/resource authorization at each service boundary.

### SEC-03 · CRITICAL · Account mutation accepts caller-directed balance changes and unfunded opening deposits

- **Evidence** The remote route includes the full account namespace at `config-server/src/main/resources/config/api-gateway.yml:39–48`. `account-service/src/main/java/com/adgbank/accountservice/controller/AccountController.java:27–31,58–65` accepts account creation and balance updates without permission checks. `account-service/src/main/java/com/adgbank/accountservice/service/AccountService.java:65–69,86–98,101–159` uses caller-selected user IDs, deposits and debit/credit amounts.
- **Impact** A bearer can request balance mutations on other accounts. Credits and opening balances directly increase spendable funds without an authorized funding source, corresponding ledger posting or settlement event.
- **Fix** Restrict balance posting to an authenticated ledger workload, authorize account operations against the authenticated subject, and derive all spendable credits from verified, balanced funding operations.

### SEC-04 · CRITICAL · Transfers and customer data have no object-level authorization

- **Evidence** `transaction-service/src/main/java/com/adgbank/transactionservice/controller/TransactionController.java:27–54` accepts source/target identifiers and exposes unscoped ledger queries. `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:55–64,69–93,121–150` loads and debits the selected source without proving the caller may spend from it. `account-service/src/main/java/com/adgbank/accountservice/controller/AccountController.java:34–55` and `user-service/src/main/java/com/adgbank/userservice/controller/UserController.java:49–65` expose account and user lookups without ownership checks. `user-service/src/main/java/com/adgbank/userservice/service/UserService.java:132–139` includes email and name in user responses.
- **Fix** Authorize every mutation and query against a trusted subject and tenant, restrict administrative collection endpoints by role, and minimize fields returned by recipient lookup.

### SEC-05 · CRITICAL · The deployed JWT trust boundary uses a checked-in shared secret by default

- **Evidence** `api-gateway/src/main/java/com/adgbank/apigateway/util/JwtUtil.java:22–31`, `user-service/src/main/java/com/adgbank/userservice/security/JwtService.java:20–39` and `config-server/src/main/resources/config/api-gateway.yml:4–5` define the same fallback key. `docker-compose.yml:159–166,271–275` provides no override.
- **Impact** The default key cannot distinguish legitimate issuer signatures from signatures produced by another party with repository access.
- **Fix** Centralize signing in an issuer with provisioned asymmetric keys, publish only verification keys, require issuer and audience checks, fail startup when key material is missing and invalidate existing tokens signed under the exposed default.

### SEC-06 · CRITICAL · Vault signing and key creation lack purpose and identity restrictions

- **Evidence** `config-server/src/main/resources/config/api-gateway.yml:62–72` forwards the whole Vault namespace to any authenticated user. `pqc-vault-service/src/main/java/com/adgbank/pqcvault/controller/PqcVaultController.java:40–55,67–78` and `pqc-vault-service/src/main/java/com/adgbank/pqcvault/service/PqcVaultServiceImpl.java:44–64,73–87,135–149` accept account labels and data/key identifiers without an operation-level authorization decision.
- **Fix** Make key lifecycle and signing internal, authorize specific workload identities and key purposes, and sign only validated operations bound to the applicable key, account and command.

### SEC-07 · HIGH · PQC protections fail open or validate data detached from the posting

- **Evidence** `account-service/src/main/java/com/adgbank/accountservice/service/AccountService.java:71–95,121–151` allows creation without a key and verifies only when a signature is supplied. The verified payload is selected from request fields at `common-dto/src/main/java/com/adgbank/common/dto/UpdateBalanceRequest.java:18–23`. `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:120–150` continues on signing failure.
- **Impact** The protected path can accept unsigned debits. A signature check alone provides no proof that the verified payload matches the eventual posting or has never been consumed.
- **Fix** Fail closed where policy requires a key or signature, reconstruct the canonical payload from trusted operation data, and bind the signature to the actual accounts, legs, currencies, amounts, operation identity and replay protection.

### SEC-08 · HIGH · Recoverable Vault private keys depend on a public deterministic encryption default

- **Evidence** `pqc-vault-service/src/main/resources/application.yml:4–5` and `config-server/src/main/resources/config/pqc-vault-service.yml:4–5` provide the default. `pqc-vault-service/src/main/java/com/adgbank/pqcvault/crypto/AesGcmCipher.java:30–45,63–76,99–106` derives the AES key from it, and `pqc-vault-service/src/main/java/com/adgbank/pqcvault/service/PqcVaultServiceImpl.java:49–61,76–83` stores and retrieves encrypted private keys. Compose provisions no replacement at `docker-compose.yml:94–101`.
- **Fix** Require versioned KMS/HSM-backed keys, support envelope-key rotation, and assess and rotate persisted material protected by the default.

### SEC-09 · HIGH · User provisioning grants a shared preset password to login-enabled accounts

- **Evidence** `user-service/src/main/java/com/adgbank/userservice/controller/UserController.java:43–47` exposes the documented admin provisioning operation without a role check. `user-service/src/main/java/com/adgbank/userservice/service/UserService.java:86–97,110–128` assigns a fixed default password and permits ordinary login for those rows.
- **Fix** Restrict provisioning to authorized administrators, require one-time enrollment before activating accounts, and revoke or reset credentials and sessions for accounts created through the shared-password path.

### SEC-10 · HIGH · Config, service registry and management surfaces are reachable without a production trust boundary

- **Evidence** `docker-compose.yml:38–41,67–69,130–134,271–280` publishes infrastructure and market ports and uses HTTP for Config Server and Eureka. `config-server/pom.xml:19–33` and `eureka-server/pom.xml:19–37` omit authentication dependencies. `config-server/src/main/resources/config/application.yml:8–15` and `api-gateway/src/main/resources/application.yml:79–139` expose detailed management information and internal service API documentation. The supplied topology publishes Gateway over HTTP at `docker-compose.yml:271–280`.
- **Impact** Clients with host network reachability can access control-plane and operational data. The registry lacks workload authentication and the stack does not protect bearer tokens or control-plane traffic in transit on its own.
- **Fix** Place control-plane services on private networks, require authenticated TLS and restrict registry writes and management endpoints. Terminate HTTPS at the public entry point and keep internal documentation private.

### SEC-11 · CRITICAL · The published Config Server resolves a version with vendor-confirmed path traversal

- **Evidence** `pom.xml:6–10,21–27,43–50` resolves Spring Cloud Config 4.1.3. `config-server/pom.xml:19–23` includes the server, `config-server/src/main/resources/application.yml:7–13` enables the native repository and `docker-compose.yml:38–41` exposes the service. Version 4.1.3 is in the affected ranges for CVE-2026-40982 and native repository disclosure CVE-2026-47894. Exact file reachability under this repository configuration was untested. [CVE-2026-40982](https://spring.io/security/cve-2026-40982/) · [CVE-2026-47894](https://spring.io/security/cve-2026-47894/)
- **Fix** Use a supported Boot/Cloud combination with both Config Server fixes, isolate the server, require authenticated access and examine historical access if the service has already been published.

### SEC-12 · HIGH · Gateway and password verification resolve affected dependencies

- **Evidence** `pom.xml:6–10,21–27,43–50` currently resolves Gateway 4.1.5 and Spring Security 6.3.4. `api-gateway/pom.xml:19–23` enables Gateway with affected forwarding-header behavior. `user-service/pom.xml:36–39`, `user-service/src/main/java/com/adgbank/userservice/config/SecurityConfig.java:17–20` and `user-service/src/main/java/com/adgbank/userservice/service/UserService.java:68,86–94` use affected BCrypt password matching. `common-dto/src/main/java/com/adgbank/common/dto/RegisterRequest.java:20–22` permits passwords above BCrypt's effective limit. The inspected authorization logic uses no proxy-derived identity. [Spring Cloud compatibility and support](https://spring.io/projects/spring-cloud/) · [CVE-2025-41235](https://spring.io/security/cve-2025-41235/) · [CVE-2026-47825](https://spring.io/security/cve-2026-47825/) · [CVE-2025-22228](https://spring.io/security/cve-2025-22228/)
- **Fix** Upgrade the paired Boot/Cloud release train. Reject untrusted forwarding headers and explicitly configure trusted proxies. Enforce a consistent password policy for registration and login and plan updates for existing overlong-password hashes.

### SEC-13 · MEDIUM · JWT claims are parsed repeatedly with incomplete identity validation

- **Evidence** `api-gateway/src/main/java/com/adgbank/apigateway/util/JwtUtil.java:26–57` verifies signature and expiration without requiring issuer, audience or a positive user ID. `api-gateway/src/main/java/com/adgbank/apigateway/filter/AuthenticationFilter.java:67–87` reparses for identity after validation, conditionally sets identity headers and leaves incoming values intact if claims are absent. `user-service/src/main/java/com/adgbank/userservice/security/JwtService.java:20–40` defines token generation and expiry.
- **Fix** Validate once with explicit issuer, audience, required claim types and positive identity. Strip client-supplied identity headers and use trusted service authentication and end-user claims downstream.

### SEC-14 · MEDIUM · Password-only login has weak acceptance and lacks checked-in throttling

- **Evidence** `user-service/src/main/java/com/adgbank/userservice/controller/UserController.java:29–40` and `user-service/src/main/java/com/adgbank/userservice/service/UserService.java:57–69,86–94` expose authentication without account throttling, and only existing accounts trigger password comparison. `common-dto/src/main/java/com/adgbank/common/dto/RegisterRequest.java:20–22` admits six-character passwords.
- **Fix** Apply distributed throttling and comparable work for unknown users, reject common passwords, require stronger credentials and introduce MFA for sensitive activity.

### SEC-15 · MEDIUM · Legacy Dilithium3 is represented as FIPS 204

- **Evidence** `pqc-vault-service/src/main/java/com/adgbank/pqcvault/crypto/PqcDilithiumEngine.java:15–21,38–46,64–72,94–102` claims FIPS 204 while using legacy Dilithium3 APIs. `pom.xml:26,68–76` pins Bouncy Castle 1.78.1. FIPS 204 specifies ML-DSA. [NIST FIPS 204](https://csrc.nist.gov/pubs/fips/204/final)
- **Fix** Correct algorithm metadata, use a supported standardized ML-DSA implementation if required, and migrate or version existing keys and signatures with interoperability tests.

### SEC-16 · MEDIUM · Cross-origin production browser clients are blocked

- **Evidence** `api-gateway/src/main/resources/application.yml:11–25` and `config-server/src/main/resources/config/api-gateway.yml:10–24` allow only two localhost origins. A UI hosted at a separate deployment origin fails browser CORS checks.
- **Fix** Use same-origin ingress or configure an explicit allowlist per environment. Verify browser preflight for authenticated routes.

## Monetary services, persistence and Circuit Breaker

### FIN-01 · CRITICAL · A transfer can commit one or both balance legs without a matching durable record

- **Evidence** `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:67–69,141–196` wraps its own repository transaction around separately committed remote debit and credit calls. It compensates on any credit exception and logs a compensation failure, then inserts the completed record after the remote mutations.
- **Impact** A debit followed by a crash or a lost response can strand funds. A credit can commit before its response is lost, and a blind refund can leave both customers credited. A local persistence failure can leave completed balance movements without a corresponding transaction record.
- **Fix** Post balanced immutable journal entries inside one database transaction where possible. If posting spans services, persist operation and leg states before remote effects, use atomic idempotent leg posting, and reconcile unknown outcomes through durable recovery and compensations.

### FIN-02 · CRITICAL · Idempotency is checked before execution but enforced only after money moves

- **Evidence** `transaction-service/src/main/java/com/adgbank/transactionservice/controller/TransactionController.java:27–35` makes the key optional. `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:74–83,141–193` checks a global key and returns the first matching record without comparing caller or request, then posts before the unique insert. `transaction-service/src/main/java/com/adgbank/transactionservice/entity/TransactionEntity.java:16–17` enforces uniqueness only on the late record. `account-service/src/main/java/com/adgbank/accountservice/service/AccountService.java:102–159` does not persist posting IDs.
- **Impact** Concurrent duplicates can post repeatedly before one insert loses the race. A retry without a key is a new operation. Reusing an existing key with a different caller or intent returns the earlier result.
- **Fix** Require and atomically reserve a bounded caller-scoped key and request fingerprint before any effects. Return a conflict for a changed request and persist an atomic uniqueness constraint with each debit, credit and reversal posting.

### FIN-03 · CRITICAL · Concurrent balance mutations use an unlocked read/check/write

- **Evidence** `account-service/src/main/java/com/adgbank/accountservice/service/AccountService.java:101–115,151–159` reads balance, checks available funds and later writes an absolute amount. `account-service/src/main/java/com/adgbank/accountservice/repository/AccountRepository.java:10–15` has no locking update and `account-service/src/main/java/com/adgbank/accountservice/entity/AccountEntity.java:12–34` has no version column.
- **Impact** Multiple requests can pass the same funds check. Debits can overwrite each other while both destination credits persist. Credits can also be lost under concurrent writes.
- **Fix** Apply status and funds checks in a conditional atomic database update or use row locking/version checks within the posting transaction. Apply constraints and verify the invariant with parallel PostgreSQL tests.

### FIN-04 · HIGH · The transaction breaker converts errors into a queue with no recovery consumer

- **Evidence** `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:67–83,199–221` guards validation, remote operations and persistence with one breaker and a `Throwable` fallback. The fallback saves `PENDING_FALLBACK` with RUB and synthetic conversion metadata supplied by `transaction-service/src/main/java/com/adgbank/transactionservice/entity/TransactionEntity.java:57–60`. `transaction-service/src/main/java/com/adgbank/transactionservice/controller/TransactionController.java:27–36` returns 202 for all non-success results. No retry worker consumes this state.
- **Impact** Business rejections and ambiguous posting failures can appear queued indefinitely. Existing key lookup can keep returning that state, while new invocations during an open circuit try to insert another row for the same key.
- **Fix** Classify business errors separately from dependency failures and apply breakers per dependency. Deliver 202 only after durable reservation and scheduling with status tracking. Derive outcome metadata from known state and reconcile partially applied operations.

### FIN-05 · HIGH · Validation of transaction metadata and monetary bounds happens after side effects

- **Evidence** `transaction-service/src/main/java/com/adgbank/transactionservice/controller/TransactionController.java:29–35` accepts an unbounded key. `common-dto/src/main/java/com/adgbank/common/dto/CreateTransactionRequest.java:15–19` provides neither complete amount bounds nor a description limit. `transaction-service/src/main/java/com/adgbank/transactionservice/entity/TransactionEntity.java:16–17,25–32,49–50` requires a 64-character key, 255-character description and bounded numeric fields. The record is inserted after posting at `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:141–193`. The public conversion endpoint at `market-rate-service/src/main/java/com/adgbank/marketrate/controller/MarketRateController.java:50–65` also accepts an unbounded decimal before arithmetic in `market-rate-service/src/main/java/com/adgbank/marketrate/service/MarketRateServiceImpl.java:64–74`.
- **Impact** Database rejection can leave monetary effects without history. Unbounded input magnitude or scale can also inflate decimal processing cost.
- **Fix** Validate string lengths and allowed decimal representation, scale and magnitude before remote effects or conversion arithmetic. Reserve a valid durable transaction record first and classify validation failures as client errors.

### FIN-06 · HIGH · Rounded zero amounts and prematurely rounded FX rates reach settlement

- **Evidence** `common-dto/src/main/java/com/adgbank/common/dto/CreateTransactionRequest.java:15–17` and `common-dto/src/main/java/com/adgbank/common/dto/UpdateBalanceRequest.java:10–13` use a shared minimum across assets. `account-service/src/main/java/com/adgbank/accountservice/entity/AccountEntity.java:53–58` and `account-service/src/main/java/com/adgbank/accountservice/service/AccountService.java:110–114,151–158` round before posting without rechecking positivity. `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:93–117,141–174` does not validate both rounded legs before its debit. `market-rate-service/src/main/java/com/adgbank/marketrate/service/MarketRateServiceImpl.java:23–25,53–57,70–74,105–107` rounds the cross-rate to eight decimals before multiplication.
- **Impact** A positive request can become a zero posting or the credit leg can fail after debiting. Small FX rates lose relative precision and can yield the wrong target amount.
- **Fix** Validate both positive, representable legs before execution using explicit asset rules. Compute at sufficient internal precision and round at the final settlement boundary under a documented policy.

### FIN-07 · HIGH · Fixed sample FX rates are presented as live and used to settle money

- **Evidence** `market-rate-service/src/main/java/com/adgbank/marketrate/service/MarketRateServiceImpl.java:27–39,49–61` serves hard-coded prices with request-time timestamps. `market-rate-service/src/main/java/com/adgbank/marketrate/controller/MarketRateController.java:50–51` describes live conversion. `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:103–116` settles directly from that response without a quote identity, expiry or validation of the price's age.
- **Fix** Restrict sample prices to isolated demos. Require a trusted price source with observation time and an expiring executable quote that binds both assets, the amounts and rounding policy to the operation.

### FIN-08 · HIGH · Gateway couples five breaker lifecycles and can return before posting finishes

- **Evidence** All five routes use the same breaker name without status-code rules in `api-gateway/src/main/resources/application.yml:26–77` and `config-server/src/main/resources/config/api-gateway.yml:25–83`. Pinned Gateway 4.1.5 creates breaker instances by configured ID, and returned HTTP errors require explicit status classification. The resolved Reactive Resilience4j time limiter defaults to one second, while the resolved Feign client defaults to 10 seconds for connect and 60 seconds for read. `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:67–69,85–174` makes serial blocking calls with no end-to-end deadline. [Spring Cloud Gateway 4.1 CircuitBreaker](https://docs.spring.io/spring-cloud-gateway/docs/4.1.x/reference/html/#tripping-the-circuit-breaker-on-status-codes)
- **Impact** Exceptions from one dependency can interrupt unrelated routes. A Gateway fallback can return while the write continues downstream. Normal downstream 5xx responses do not contribute to the default breaker configuration.
- **Fix** Use per-dependency breaker IDs and explicit failure and timeout policies. Set coherent deadlines across callers and provide an authoritative status lookup so a timeout can be resolved without issuing another payment.

### FIN-09 · MEDIUM · Account number generation has a format mismatch and a provisioning race

- **Evidence** `account-service/src/main/java/com/adgbank/accountservice/controller/AccountController.java:52–55` documents 20 digits. `account-service/src/main/java/com/adgbank/accountservice/service/AccountService.java:65–95,162–184` produces 18 digits with an existence check before insert and requests a key first. `account-service/src/main/java/com/adgbank/accountservice/entity/AccountEntity.java:19–20` enforces uniqueness at insert. The Vault independently persists the key at `pqc-vault-service/src/main/java/com/adgbank/pqcvault/service/PqcVaultServiceImpl.java:25,45–64`.
- **Impact** A concurrent collision can fail the account insert after allocating a key, leaving an orphan. Consumers validating the documented format reject generated numbers.
- **Fix** Choose and enforce one format, reserve numbers atomically, and bind Vault provisioning to durable idempotent onboarding and cleanup.

### FIN-10 · MEDIUM · Market client and server disagree on wire fields

- **Evidence** `market-rate-service/src/main/java/com/adgbank/marketrate/dto/ConversionResponse.java:9–26` and `common-dto/src/main/java/com/adgbank/common/dto/MarketConversionResponse.java:6–13` disagree on source/target and input amount property names. The same source/target drift appears at `market-rate-service/src/main/java/com/adgbank/marketrate/dto/ExchangeRateResponse.java:9–20` and `common-dto/src/main/java/com/adgbank/common/dto/MarketRateResponse.java:6–10`. The transfer currently consumes the matching rate and converted amount fields.
- **Fix** Share or generate a single wire contract and add HTTP serialization assertions for all fields used by clients.

### FIN-11 · MEDIUM · Registration has an ambiguous login namespace and duplicate insert race

- **Evidence** `common-dto/src/main/java/com/adgbank/common/dto/RegisterRequest.java:7–14` admits email-shaped usernames. `user-service/src/main/java/com/adgbank/userservice/entity/UserEntity.java:15–19` independently constrains username/email uniqueness, while `user-service/src/main/java/com/adgbank/userservice/repository/UserRepository.java:10–15` requests one result across both columns. `user-service/src/main/java/com/adgbank/userservice/service/UserService.java:57–70,86–90,110–128` checks existence before insert and normalizes some values only after checks. `user-service/src/main/java/com/adgbank/userservice/exception/GlobalExceptionHandler.java:33–42,73–82` does not translate database uniqueness errors to the intended conflict response.
- **Impact** Legitimate rows can match a single login identifier ambiguously, and parallel or differently normalized duplicate registrations can return 500.
- **Fix** Use disjoint identifier formats or a globally unique normalized login namespace. Normalize once, migrate existing collisions, align validation with database bounds and map uniqueness violations to a conflict.

### FIN-12 · MEDIUM · Existing financial tests bypass real transaction, breaker and PostgreSQL paths

- **Evidence** `transaction-service/src/test/java/com/adgbank/transactionservice/TransactionServiceTest.java:36–50,176–188` mocks dependencies and invokes the fallback directly. `transaction-service/src/test/java/com/adgbank/transactionservice/TransactionControllerIntegrationTest.java:32–43,78–101` mocks the service. `account-service/src/test/java/com/adgbank/accountservice/AccountServiceTest.java:36–48` and `account-service/src/test/java/com/adgbank/accountservice/AccountControllerIntegrationTest.java:35–46` likewise bypass production persistence in the relevant checks.
- **Fix** Add PostgreSQL concurrency and exact-decimal tests, real breaker/proxy tests, and controlled dependency-failure tests that assert final balance and journal invariants. No separate savings or interest backend was present to validate.

## React client

### FE-01 · CRITICAL · A release build automatically shares a demo customer session

- **Evidence** `frontend/src/api/client.ts:46–87,100–115` automatically logs in or registers with fixed bundled credentials and repeats the process after a 401. `frontend/src/App.tsx:102–126` and `frontend/src/api/client.ts:305–317,338–347` hard-code customer 1 and seed the UI with a fabricated active account. The application never derives the account scope from the authenticated identity.
- **Impact** Browsers share a customer identity on a reachable backend. If the demo customer has a different database ID, requests still address customer 1. This combines with missing backend ownership checks to expose the wrong customer's data and operations.
- **Fix** Require explicit authentication and derive customer scope server-side from the subject. Isolate demo builds from all real backends and keep demo credentials out of production artifacts. Scope and clear cached data per session.

### FE-02 · CRITICAL · Recipient selection can submit a different account from the one shown

- **Evidence** `frontend/src/components/modals/NewPayeeModal.tsx:14,18–36` assigns a random numeric account ID independently of the entered account number. `frontend/src/components/modals/TransferModal.tsx:25–38,67–85,188–208` initializes its selection once from props or the fixture list, renders fixture recipients, and submits the numeric ID. `frontend/src/App.tsx:283–287,345–359,559–561` changes the preselected payee without remounting the modal.
- **Impact** A new recipient can resolve to an unrelated existing account. Selecting a quick recipient or changing the active account can leave earlier form state selected. A successful response may represent an irreversible payment to the wrong destination.
- **Fix** Resolve destination identifiers on the server, validate and display the resolved recipient and transfer details, and initialize the form from the current source and recipient on each opening. Remove seeded IDs from live flows and add recipient-binding regression tests.

### FE-03 · HIGH · The browser labels rejected and unknown money operations as completed

- **Evidence** `frontend/src/api/client.ts:4–9,305–387,390–485,568–610` falls back to fixtures on read failures and creates local success records on certain transfer, exchange, account-opening and top-up failures. Its transfer and exchange handlers accept only 200/201 as live results, whereas `transaction-service/src/main/java/com/adgbank/transactionservice/controller/TransactionController.java:27–36` documents and returns 202 for queued transfers. `frontend/src/App.tsx:129–166,189–204,473–478` announces success after these paths resolve.
- **Impact** A 202, lost response, server error or rejected exchange can appear completed. User retries after an ambiguous response receive a new key at `frontend/src/api/client.ts:390–397,437–454,568–576` and can create additional monetary effects. Read failures can also present stale live objects mixed with demo values.
- **Fix** Remove fixture fallback from live flows, preserve an operation ID and idempotency key across retries, render pending, terminal and unknown outcomes explicitly and reconcile uncertain outcomes against a server status API. Keep authoritative account data immutable in the client.

### FE-04 · CRITICAL · Stock and crypto purchases can debit the bank without a durable purchase

- **Evidence** `frontend/src/api/client.ts:488–565` sends raw balance debits, then updates in-memory holdings and creates local transaction objects irrespective of debit outcome. `frontend/src/App.tsx:481–520` confirms execution and holding credit after these methods return.
- **Impact** A live debit can persist while the apparent trade and portfolio position disappear on reload. A failed debit can still appear as an executed trade. Quote and account currencies are also independent at `frontend/src/components/modals/StockTradeModal.tsx:35–54`, `frontend/src/components/modals/CryptoTradeModal.tsx:35–53` and `frontend/src/App.tsx:485–489,506–510`.
- **Fix** Disable live trading controls until a server-side order, settlement and custody ledger provides an authoritative, idempotent result. Bind quote denomination and funding currency to the order.

### FE-05 · HIGH · Logout preserves credentials and customer data

- **Evidence** `frontend/src/components/modals/UserProfileModal.tsx:190–198` invokes a callback. `frontend/src/App.tsx:531–537` only shows a logout toast, and the module-level query cache at `frontend/src/App.tsx:52–59,112–126` uses keys without customer scope. `frontend/src/api/client.ts:24–43` persists the bearer and a copy of the login response in script-readable browser storage.
- **Impact** The current browser can continue authenticated requests after a reported logout. Same-origin script access includes the persisted bearer, and cached banking data can persist across an identity change.
- **Fix** Implement real logout, invalidate the server session or refresh credential as appropriate, cancel and clear customer queries, and remove stored token/profile copies. Prefer a secure session boundary with HttpOnly cookies and CSRF controls where applicable.

### FE-06 · HIGH · Live history shows outgoing transactions as credits and misstates FX receipts

- **Evidence** `common-dto/src/main/java/com/adgbank/common/dto/TransactionDto.java:6–19` includes source, destination and separate FX amounts/currencies. `frontend/src/types/api.ts:21–33` omits destination amount and currency. `frontend/src/components/revolut/TransactionsSection.tsx:92–98,133–139`, `frontend/src/components/modals/StatementModal.tsx:109–112,131–138` and `frontend/src/components/modals/TransactionDetailsModal.tsx:18–23,41–47` infer direction from the sign, while the backend stores the requested positive source amount at `transaction-service/src/main/java/com/adgbank/transactionservice/service/TransactionService.java:183–193`. The client uses hard-coded quotes and defaults unknown rates to 1 at `frontend/src/utils/currency.ts:51–71`, then announces locally calculated proceeds at `frontend/src/App.tsx:189–204`.
- **Impact** Statements and dashboards can report reversed movement direction or show the amount in the wrong currency. The displayed exchange result can differ from posted funds.
- **Fix** Use account-relative signed postings with authoritative source and destination values. Bind FX confirmation to a server-issued quote and display the server's actual execution result.

### FE-07 · HIGH · Card security controls and top-up presentation promise operations without a corresponding workflow

- **Evidence** `frontend/src/App.tsx:98–100,170–187,206–220` implements card freeze, limit and issuance in component state. `frontend/src/components/modals/HubServicesModal.tsx:61–66` displays an activation claim via an alert. `frontend/src/api/client.ts:568–605` performs a ledger balance credit or fabricates a top-up and presents it as card-funded.
- **Impact** Customers can believe protection is active, a card was issued or money was collected from an external funding source when the corresponding action was never performed.
- **Fix** Gate demo controls behind demo mode. Use authenticated, durable issuer and payment workflows and report their verified state in the interface.

### FE-08 · MEDIUM · Account-opening contract and supported currencies diverge

- **Evidence** `frontend/src/api/client.ts:311–318,338–347` sends `initialBalance`; the backend field is `initialDeposit` at `common-dto/src/main/java/com/adgbank/common/dto/CreateAccountRequest.java:10–19`. `frontend/src/components/modals/ExchangeModal.tsx:20–28` and `frontend/src/components/modals/AccountSwitcherModal.tsx:28,87–97` offer GBP and omit USDT, whereas the backend account contract admits RUB, USD, EUR, BTC and USDT.
- **Impact** The supposed default funding is not applied on the server, and a GBP account request is rejected but can appear successful through the account fallback.
- **Fix** Generate or verify client contracts against the service schema and fetch supported currencies from the backend. Model account opening and funding as separate operations.

### FE-09 · HIGH · JavaScript floating point is the client monetary wire and calculation type

- **Evidence** `frontend/src/types/api.ts:11–16,21–28,40–44`, `frontend/src/components/modals/TransferModal.tsx:46–54,75–79`, `frontend/src/components/modals/ExchangeModal.tsx:35–38,51–55` and `frontend/src/api/client.ts:410–418,463–469` parse, transmit, multiply and accumulate monetary data as binary64 values. The persistence models admit 24 decimal digits at scale eight in `account-service/src/main/java/com/adgbank/accountservice/entity/AccountEntity.java:22–23` and `transaction-service/src/main/java/com/adgbank/transactionservice/entity/TransactionEntity.java:25–38`.
- **Impact** Valid large balances cannot round-trip at database precision. Fixed two/six decimal display rules can mask or truncate an asset's supported precision.
- **Fix** Use decimal strings with asset metadata or exact minor-unit integers end-to-end. Validate scale and bounds at input and keep calculations and rounding at documented authoritative boundaries.

### FE-10 · HIGH · Static deployment has no defined API ingress

- **Evidence** `frontend/src/api/client.ts:4–6,51–67` uses relative `/api` paths. `frontend/vite.config.ts:7–15` proxies them in the development server. `frontend/package.json:6–13` builds static output, while `docker-compose.yml:262–288` ends without a frontend service or an ingress serving the bundle and forwarding `/api`.
- **Impact** A standalone static deployment using the repository configuration cannot reach the gateway. The fixture fallback can conceal the broken deployment.
- **Fix** Provide a production HTTPS origin serving the frontend and reverse-proxying `/api` to an internal Gateway, or provision explicit supported origins with matching CORS and authentication. Verify production bundle routing. [Vite server options](https://v8.vite.dev/config/server-options)

### FE-11 · MEDIUM · Statement CSV generation omits CSV escaping and spreadsheet safety

- **Evidence** `frontend/src/components/modals/StatementModal.tsx:39–60` concatenates raw cells with commas and linefeeds into a data URL and reports an official statement. The exported rows are client-filtered and use the same presentation data affected by FE-03 and FE-06.
- **Impact** Delimiters, line breaks and URL-reserved characters can corrupt an export. Formula-like text in a future live merchant field can be evaluated by spreadsheet software.
- **Fix** Generate statements from authoritative postings, identify the applied period/filter, and use a CSV encoder with spreadsheet-safe text handling and a Blob download.

### FE-12 · MEDIUM · Browser tests permit offline-demo success as proof of banking integration

- **Evidence** `frontend/playwright.config.ts:10–18` starts Vite only and may reuse an existing server. `frontend/e2e/banking-flow.spec.ts:19–42` checks the success screen and dismissal without checking a server transaction, the final balances or a unique test customer. `frontend/src/api/__tests__/api_integration.test.ts:33–38,67–81` treats synthetic fallback as expected behavior.
- **Impact** The suite can pass when Gateway, auth, persistence and transfers are unavailable. Against a running local backend it may exercise real development data.
- **Fix** Make fixture-based tests explicit. Run a separate suite against a disposable PostgreSQL-backed test stack with isolated identities, authoritative posting assertions and failure paths for 202, timeouts and rejected operations.

### FE-13 · HIGH · The frontend login request never supplies the required username field

- **Evidence** `frontend/src/api/client.ts:51–74` sends `usernameOrEmail`. `common-dto/src/main/java/com/adgbank/common/dto/LoginRequest.java:5–10` requires `username`, and `user-service/src/main/java/com/adgbank/userservice/service/UserService.java:86–94` reads that field to look up either username or email.
- **Impact** A fresh browser with an existing demo user cannot acquire a session via the login branch. The registration fallback then encounters an existing user, and the dashboard can switch to simulated data.
- **Fix** Align the generated request schema with the server, require an explicit login flow, and test fresh browser, existing customer and expired-session states against the actual API contract.

### FE-14 · HIGH · The client fabricates external receiving details

- **Evidence** `frontend/src/components/modals/AccountDetailsModal.tsx:19–28,48–77` constructs an IBAN-like string from the database ID and offers a fixed SWIFT identifier as copyable payment details. `frontend/src/components/modals/QRReceiveModal.tsx:15–19,45–71` exposes the same demo link to every customer and renders an icon rather than a scannable payment QR.
- **Impact** An external transfer can fail or be misdirected when these details are shared as valid receiving instructions.
- **Fix** Display only verified, account-specific details provisioned by the banking partner. Disable unimplemented rails and issue authorized, expiring, account-specific links and QR codes for supported rails.

### FE-15 · HIGH · Account retrieval triggers competing account creation

- **Evidence** `frontend/src/App.tsx:52–59,112–117` loads accounts through a query. `frontend/src/api/client.ts:305–324` writes a new account each time the read observes an empty list. `account-service/src/main/java/com/adgbank/accountservice/entity/AccountEntity.java:12–34` only constrains account-number uniqueness.
- **Impact** Parallel sessions and retries after a lost response can create more than one live EUR account for the onboarding operation.
- **Fix** Keep account retrieval read-only. Move default account provisioning into an explicit, server-owned provisioning step with an atomic idempotency constraint.

### FE-16 · MEDIUM · Spending analytics misclassifies activity, time and currency

- **Evidence** `frontend/src/components/modals/AnalyticsModal.tsx:32–43,101–117,142–159,189–195` filters by negative amount without account-relative posting data, sums values under one displayed currency, labels rolling intervals as current periods and uses a fixed budget.
- **Impact** Real outgoing transactions can be omitted, sums can mix currencies, and the UI can report misleading period and budget figures.
- **Fix** Aggregate authoritative account-relative postings in a defined currency, use real calendar boundaries and load the customer budget from persisted settings.

### FE-17 · MEDIUM · Modal layers do not isolate keyboard interaction

- **Evidence** `frontend/src/components/ui/ModalSheet.tsx:15–29,37–49,68–90` omits dialog semantics, focus management and an accessible name on the close button. Mounted sheets independently install Escape handlers and reset the body's overflow.
- **Impact** Keyboard users can reach obscured controls. A nested sheet can close another layer or restore scrolling prematurely.
- **Fix** Manage focus, background inertness and scroll locking in a single accessible dialog stack. Add keyboard and layered-modal checks.

### FE-18 · MEDIUM · The only browser journey fails before reaching the transfer flow

- **Evidence** `frontend/e2e/banking-flow.spec.ts:8–14` expects an outdated search placeholder and an Exchange button in the initial quick actions. `frontend/src/components/revolut/TopNavBar.tsx:50–62` renders different placeholder text and `frontend/src/components/revolut/AccountHero.tsx:72–94` now renders Transfer in the quick actions. The Chromium run failed on the search assertion at line 9.
- **Fix** Use stable accessibility-based selectors tied to current controls, update the asserted navigation, and separate startup, demo journey and real banking integration checks.

## Verification

| Check | Result |
|---|---|
| Maven Wrapper reactor tests on Windows, Java 23 targeting Java 21 | Passed. 62 tests, zero failures or errors. |
| Clean frontend dependency install with Node 24 and npm 11 | Passed on retry after an initial registry connection reset. |
| Frontend production build and TypeScript check | Passed. Vite reported a 647 kB minified JavaScript chunk. |
| Frontend lint | Passed with four warnings at `frontend/src/api/client.ts:60`, `frontend/src/components/modals/GlobalSearchModal.tsx:117`, `frontend/src/components/modals/AnalyticsModal.tsx:34` and `frontend/src/App.tsx:109`. |
| Frontend Vitest | Passed. 16 tests across four files. |
| Frontend Playwright Chromium with an isolated frontend and no running bank backend | Failed. The only test timed out on the obsolete selector at `frontend/e2e/banking-flow.spec.ts:9` before submitting a transfer. |
| npm production dependency advisory check | Registry reported zero advisories in the production dependency set. Vendor checks for Java were targeted to the listed dependencies. |
| Compose parsing and Linux Git mode | `docker compose config --quiet` passed. Git mode for `mvnw` is `100644`. The Docker Desktop Linux engine was unavailable, so image builds, PostgreSQL initialization and live Compose integration were unverified. |
| Configuration and dependency inspection | Local binding checks confirmed the Config Server property-source collision and verified that the checked-in Eureka YAML map and Compose override resolve to the intended service URL. Dependency BOMs and pinned breaker and Feign implementations were inspected locally. |

Maven, npm and browser checks ran in disposable copies. Cloud, route and financial integrity findings are based on source, resolved framework behavior and the supplied deployment topology. The audit did not submit real transfers, exercise concurrent writes against PostgreSQL, or test exploitability against a deployed service.

## Remediation order

1. Isolate service and database ports, enforce authentication and ownership at each boundary, replace exposed defaults and upgrade the affected dependencies.
2. Make balance postings atomic and idempotent, add durable recovery and reconciliation, and enforce monetary and FX contracts before applying postings.
3. Keep the frontend live and demo modes isolated. Require authoritative recipient resolution, provisioned receiving details and server-confirmed outcomes. Disable features without a durable backend workflow.
4. Correct the Linux build and PostgreSQL migration path. Gate deployment on clean image builds, authenticated PostgreSQL-backed end-to-end checks, concurrency tests and controlled failure tests.

The requested deployment, gateway and service audit used static source and Git metadata review. No builds or tests were run for this pass.
