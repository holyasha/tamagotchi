# Инвентаризация стенда

| Сервис | Порт внутри сети | Зависимости и конфигурация | Проверка состояния |
|---|---:|---|---|
| entry | 18088 | Nginx направляет OAuth-запросы в Keycloak, остальные запросы в gateway | `GET /entry-health` |
| gateway-service | 8088, управление 9088 | `REDIS_HOST`, `TAMAGOTCHI_API_URL`, `OIDC_ISSUER`, `LAB_BFF_CLIENT_SECRET` через Compose | `/actuator/health/readiness` |
| pet-service | 8080, управление 9080 | `TAMAGOTCHI_DB_URL`, `DB_USER`, `DB_PASSWORD`, `RECOMMENDATION_URL`, `OIDC_ISSUER`, `OIDC_TOKEN_URI`, `SERVICE_CLIENT_SECRET` | `/actuator/health/readiness` с проверкой БД |
| recommendation-service | 8083, управление 9083 | `OIDC_ISSUER` и JWT-аудитория recommendation | `/actuator/health/readiness` |
| PostgreSQL | 5432 | Настройки `POSTGRES_*`, том `pgdata` | `pg_isready` |
| Redis | 6379 | AOF включён, том `redis-data` | `redis-cli ping` |
| Keycloak | 8080, управление 9000 | Файл realm, пароли из `.env.lab`, том `keycloak-data` | `GET /health/ready` |

Хосту доступен порт `127.0.0.1:18088` сервиса `entry`. Остальные порты используются во внутренней сети Compose. Имя `tamagotchi.localhost` разрешается внутри сети в `entry`, поэтому issuer совпадает для браузера и Java-сервисов.
