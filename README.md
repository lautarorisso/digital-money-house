# Digital Money House

Backend de una billetera digital desarrollado con arquitectura de microservicios. Permite registrar usuarios, gestionar su perfil y cuenta, consultar saldos y movimientos, asociar tarjetas, ingresar dinero y realizar transferencias internas mediante CVU o alias.

Incluye una interfaz web propia y funciona como medio de pago de la [Tienda](https://github.com/lautarorisso/eCommerce-api), otro proyecto mío: el comprador confirma el pago desde su billetera y la compra aparece en sus movimientos.

![Compra en la Tienda pagada con la billetera](docs/demo/tienda-billetera.gif)

Una compra completa: el carrito en la [Tienda](https://github.com/lautarorisso/eCommerce-api), el pago con la billetera, la compra en los movimientos del cliente y la venta del lado del comercio. [Ver en MP4](docs/demo/tienda-billetera.mp4).

| Pagar una compra de la Tienda | Inicio | Actividad |
|---|---|---|
| ![Pantalla de pago de un pedido de la Tienda, con el saldo que queda](docs/img/pago.png) | ![Inicio con saldo, alias, CVU, últimos movimientos y compras](docs/img/inicio.png) | ![Actividad con filtros por tipo y período](docs/img/actividad.png) |

## Inicio rápido

Requiere Docker con Docker Compose, y los puertos `3306`, `4321`, `8080`, `8081`, `8083` y `8761` libres.

```bash
git clone https://github.com/lautarorisso/digital-money-house
cd digital-money-house
cp .env.example .env
docker compose up -d --build
```

`.env.example` trae valores de desarrollo que funcionan tal cual, así que no hace falta editar nada. Son públicos: en un servidor se usan otros (ver [Producción](#producción)).

- MySQL, Eureka y `users-service` solo escuchan en `localhost`. El gateway (`8080`) y Keycloak (`8081`) escuchan en toda la red de tu máquina, porque la Tienda los alcanza desde sus contenedores. Si trabajás en una red compartida, cambiá `KEYCLOAK_ADMIN_PASSWORD` y `KEYCLOAK_BACKEND_CLIENT_SECRET` antes del primer arranque.
- MySQL toma usuario y contraseña solo al crear su volumen. Si ya tenías el stack levantado con otros valores, dejá en `.env` las credenciales de MySQL que usabas, o borrá el volumen (`docker compose down -v`, que borra los datos).

El primer arranque tarda unos minutos: Keycloak importa el realm desde `docker/keycloak/realm-export.json` y los servicios se registran en Eureka. Con `docker compose ps` ves el estado de cada contenedor. Después:

| Qué | Dónde |
| --- | --- |
| Billetera (interfaz web) | http://localhost:4321 |
| Swagger de usuarios | http://localhost:8080/users-service/swagger-ui/index.html |
| Swagger de cuentas | http://localhost:8080/accounts-service/swagger-ui/index.html |
| Eureka | http://localhost:8761 |

Al abrir la billetera, cada visitante recibe una cuenta de prueba con saldo, sin registrarse.

### Con la Tienda

Para probar una compra pagada con la billetera, levantá también la [Tienda](https://github.com/lautarorisso/eCommerce-api) al lado. Los `.env.example` de los dos proyectos ya tienen los mismos secretos y la Tienda usa el puerto 8090, así que tampoco hay que editar nada:

```bash
cd ..
git clone https://github.com/lautarorisso/eCommerce-api
cd eCommerce-api
cp .env.example .env
docker compose up -d --build
```

Abrí http://localhost:8090, agregá productos al carrito y pagá con "Billetera Digital Money House": la Tienda te lleva a la billetera para confirmar y te trae de vuelta con el pedido pagado. Con el enlace "Ir a la Tienda" / "Mi billetera" pasás de un proyecto al otro.

Si ya tenías la billetera levantada con otros secretos, Keycloak no vuelve a importar el realm. Para recrearlo, desde la carpeta de la billetera:

```bash
cd ../digital-money-house
docker compose down
docker volume rm digital-money-house_keycloak-data
docker compose up -d
```

Esto borra los usuarios registrados en Keycloak, pero no sus datos en MySQL: esos usuarios ya no pueden entrar ni volver a registrarse con el mismo email. Sirve para datos de prueba (las billeteras demo se recrean solas); si querés conservar usuarios, cambiá los secretos del cliente `mostrador` en la consola de Keycloak en lugar de recrearlo.

## Tecnologías utilizadas

- Java 21 y Spring Boot 3.5.
- Spring Cloud: Eureka, API Gateway, OpenFeign y LoadBalancer.
- Spring Security, Keycloak y JWT.
- MySQL 8.4, Spring Data JPA/Hibernate y Flyway para las migraciones de usuarios.
- Docker y Docker Compose.
- Swagger/OpenAPI con springdoc.
- JUnit, Mockito, MockMvc y Spring Boot Test; H2 para las pruebas de integración de usuarios.
- Postman para pruebas de API; Git y GitHub para control de versiones.

## Arquitectura del sistema

```mermaid
flowchart TD
    F[Frontend nginx :4321] --> G[API Gateway :8080]
    C[Postman / Tienda] --> G
    G --> U[Users Service :8083]
    G --> A[Account Service :8082]
    U -->|Creación de cuenta| A
    U --> K[Keycloak :8081]
    G -->|Validación JWT| K
    A -->|Validación JWT| K
    U --> DB[(MySQL :3306)]
    A --> DB
    G -.-> E[Eureka :8761]
    U -.-> E
    A -.-> E
```

| Servicio            | Responsabilidad                                                                    |
| ------------------- | ---------------------------------------------------------------------------------- |
| `users-service`     | Registro, autenticación, cierre de sesión y perfil; crea la cuenta mediante Feign. |
| `account-service`   | Cuentas, saldos, alias, tarjetas, depósitos, transferencias y actividad.           |
| `api-gateway`       | Entrada a la API, enrutamiento y validación de JWT.                                |
| `service-discovery` | Registro y descubrimiento de servicios con Eureka.                                 |

Keycloak administra las identidades y emite los tokens. Las transferencias forman parte de `account-service`; no hay un microservicio de transacciones separado.

## Frontend

La billetera tiene su propia interfaz (`frontend/`, HTML, CSS y JavaScript sin dependencias), servida por nginx en [http://localhost:4321](http://localhost:4321). nginx también reenvía `/users-service/**` y `/accounts-service/**` al gateway, así que el navegador habla con un solo origen y no hace falta CORS.

- **Cliente o Admin:** arriba a la derecha se elige con qué billetera entrar, y cada una guarda su sesión. *Admin* es la Tienda: entra a la cuenta donde se acreditan las ventas (`POST /users-service/auth/demo-admin`, sin credenciales; la primera vez crea su identidad en Keycloak y le cambia la contraseña en cada ingreso). En "Ventas" ve lo cobrado. *Cliente* es la billetera de prueba de cada visitante.
- **Ir a la Tienda:** al lado del selector hay un enlace a la tienda, en la misma pestaña. Cada proyecto recuerda dónde estaba el usuario, así que al volver retoma esa pantalla. Su dirección sale de `MOSTRADOR_URL` (por defecto `http://localhost:8090`: el gateway de la billetera ocupa el 8080, así que la tienda corre en el 8090). El contenedor escribe `config.js` al arrancar, sin reconstruir la imagen.
- **Sin login:** cada visitante recibe al entrar una billetera de prueba propia. El frontend registra un usuario `@demo.dmh`, le agrega una tarjeta e ingresa $ 250.000 de saldo ficticio, y guarda la sesión en el navegador. Registro y login siguen disponibles en la API (Swagger y Postman).
- **Reinicio cada 6 horas** (`DEMO_MODE=true`): `users-service` borra las billeteras de prueba con sus tarjetas, movimientos, compras e identidad en Keycloak. Los movimientos de otras cuentas que apuntaban a ellas (como las ventas de la tienda) quedan, sin el vínculo, para que los saldos sigan cerrando. Al volver, el visitante recibe una billetera nueva.
- **Inicio:** saldo, alias y CVU para copiar, últimos movimientos con el saldo que dejó cada uno, y compras recientes.
- **Actividad, ingresar dinero, transferir, tarjetas, compras y perfil**, cada uno con su sección.
- **Tarjetas:** al escribir el número se agrupa de a 4 (4-6-5 en American Express), se valida con Luhn y se detecta la marca con las reglas reales de prefijos. El banco sale de una tabla de BINs **de prueba** (por ejemplo 450799 Banco Galicia, 530107 Banco Macro), no de una base real: alcanza para la demo, y un sistema real usaría una base de BINs comercial.
- **Tope de ingreso:** hasta $ 999.999,99 por ingreso desde tarjeta, validado en la API y en la interfaz.
- **Pagar en la Tienda (`#pagar/{id}`):** la tienda manda al comprador acá. Ve los productos, el total y cuánto le queda; paga o rechaza, y vuelve a la tienda. Si no le alcanza, puede ingresar dinero y volver al mismo pago.

La sesión se renueva sola con `POST /users-service/auth/refresh` antes de que venza el access token.

## Puertos y servicios

| Servicio                   | Puerto en Docker | Puerto publicado en el host |
| -------------------------- | ---------------- | --------------------------- |
| MySQL                      | `3306`           | `3306`                      |
| api-gateway                | `8080`           | `8080`                      |
| Keycloak                   | `8081`           | `8081`                      |
| users-service              | `8083`           | `8083`                      |
| service-discovery (Eureka) | `8761`           | `8761`                      |
| account-service            | `8082`           | No publicado                |
| frontend (nginx)           | `80`             | `4321`                      |

Para consumir la API, usar el gateway (`http://localhost:8080`). Los endpoints de `account-service` se acceden mediante `/accounts-service/**`; su puerto `8082` solo se utiliza dentro de la red de Docker, por lo que **no necesita estar libre en el host** al ejecutar con Compose.

## Logs y Swagger

La documentación se abre sin token desde el gateway:

- [Swagger de usuarios](http://localhost:8080/users-service/swagger-ui/index.html)
- [Swagger de cuentas y tarjetas](http://localhost:8080/accounts-service/swagger-ui/index.html)

Iniciar sesión con `POST /users-service/auth/login`. Para probar endpoints protegidos, pegar el `accessToken` en **Authorize → bearerAuth**; para logout, usar el `refreshToken` en **Authorize → refreshToken**. Ambos se ingresan sin el prefijo `Bearer`.

Los logs de consola registran login, logout, depósitos y transferencias exitosos, sin contraseñas, tokens ni datos de tarjetas:

```bash
docker compose logs -f users-service account-service
```

## Endpoints principales

Base de la API: `http://localhost:8080`. Los ejemplos son ilustrativos: usar los IDs y tokens devueltos por las propias solicitudes.

En los endpoints protegidos, enviar `Authorization: Bearer <accessToken>`. Registro y login no requieren token; logout usa el **refresh token**.

### Tabla resumida de rutas

| Método | Ruta a través del gateway                                      | Operación                              | Éxito |
| ------ | -------------------------------------------------------------- | -------------------------------------- | ----- |
| POST   | `/users-service/users/register`                                | Registrar usuario y crear su cuenta.   | `201` |
| POST   | `/users-service/auth/login`                                    | Iniciar sesión.                        | `200` |
| POST   | `/users-service/auth/refresh`                                  | Renovar la sesión con refresh token.   | `200` |
| POST   | `/users-service/user/logout`                                   | Cerrar sesión con refresh token.       | `200` |
| GET    | `/users-service/users/me`                                      | Consultar el perfil del token.         | `200` |
| GET    | `/users-service/users/{userId}`                                | Consultar perfil propio.               | `200` |
| PATCH  | `/users-service/users/{userId}`                                | Actualizar perfil.                     | `201` |
| GET    | `/accounts-service/accounts/me`                                | Consultar la cuenta del token.         | `200` |
| GET    | `/accounts-service/accounts/{accountId}`                       | Consultar cuenta y saldo.              | `200` |
| PATCH  | `/accounts-service/accounts/{accountId}`                       | Cambiar alias.                         | `201` |
| POST   | `/accounts-service/accounts/{accountId}/cards`                 | Asociar tarjeta.                       | `201` |
| GET    | `/accounts-service/cards/accounts/{accountId}/cards`           | Listar tarjetas.                       | `200` |
| GET    | `/accounts-service/cards/accounts/{accountId}/cards/{cardId}`  | Consultar tarjeta.                     | `200` |
| DELETE | `/accounts-service/cards/accounts/{accountId}/cards/{cardId}`  | Eliminar tarjeta.                      | `200` |
| POST   | `/accounts-service/accounts/{accountId}/deposits`              | Ingresar dinero desde una tarjeta.     | `201` |
| POST   | `/accounts-service/accounts/{accountId}/transferences`         | Transferir a otra cuenta del sistema.  | `200` |
| GET    | `/accounts-service/accounts/{accountId}/transferences`         | Consultar últimos cinco destinatarios. | `200` |
| GET    | `/accounts-service/accounts/{accountId}/transactions`          | Consultar últimos cinco movimientos.   | `200` |
| GET    | `/accounts-service/accounts/{accountId}/activity`              | Consultar actividad con filtros.       | `200` |
| GET    | `/accounts-service/accounts/{accountId}/activity/{transferId}` | Consultar detalle de un movimiento.    | `200` |
| POST   | `/accounts-service/payments`                                   | Crear un cobro (comercio).             | `201` |
| GET    | `/accounts-service/payments/{paymentId}`                       | Consultar un cobro (comercio).         | `200` |
| POST   | `/accounts-service/payments/{paymentId}/refund`                | Reembolsar un cobro (comercio).        | `200` |
| GET    | `/accounts-service/merchant/sales`                             | Saldo y ventas del comercio.           | `200` |
| GET    | `/accounts-service/payments/{paymentId}/checkout`              | Ver un cobro para pagarlo.             | `200` |
| POST   | `/accounts-service/payments/{paymentId}/confirm`               | Pagar un cobro con la billetera.       | `200` |
| POST   | `/accounts-service/payments/{paymentId}/reject`                | Rechazar un cobro.                     | `200` |
| GET    | `/accounts-service/accounts/{accountId}/purchases`             | Compras hechas en comercios.           | `200` |

### Usuarios y autenticación

#### Registrar usuario — `POST /users-service/users/register`

Crea el usuario y su cuenta automáticamente.

**Request**

```json
{
  "nombre": "Lautaro",
  "apellido": "Risso",
  "dni": 12345678,
  "email": "lautaro.risso@example.com",
  "telefono": "+541112345678",
  "password": "Ejemplo123!"
}
```

**Response: `201 Created`**

```json
{
  "id": 1,
  "nombre": "Lautaro",
  "apellido": "Risso",
  "dni": 12345678,
  "email": "lautaro.risso@example.com",
  "telefono": "+541112345678",
  "cvu": "00000000000000000002",
  "alias": "lautaro.risso.dmh",
  "accountId": 2
}
```

`id` identifica al usuario; `accountId`, a su cuenta. El servidor genera CVU y alias. Datos inválidos o email duplicado: `400`; servicio de cuentas no disponible: `503`.

#### Iniciar sesión — `POST /users-service/auth/login`

**Request**

```json
{ "email": "lautaro.risso@example.com", "password": "Ejemplo123!" }
```

**Response: `200 OK`**

```json
{
  "accessToken": "<accessToken>",
  "refreshToken": "<refreshToken>",
  "tokenType": "Bearer",
  "expiresIn": 300
}
```

Credenciales inválidas: `400`; usuario inexistente: `404`.

#### Perfil y cierre de sesión

| Método y ruta                         | Uso                                                      | Respuesta                                         |
| ------------------------------------- | -------------------------------------------------------- | ------------------------------------------------- |
| `GET /users-service/users/{userId}`   | Consultar el perfil propio.                              | `200`, datos del usuario.                         |
| `PATCH /users-service/users/{userId}` | Actualizar campos del perfil.                            | `201`, perfil actualizado.                        |
| `POST /users-service/user/logout`     | Enviar `Authorization: Bearer <refreshToken>`, sin body. | `200`, sin cuerpo. Refresh token inválido: `400`. |

### Cuentas, tarjetas y movimientos

#### Consultar cuenta y saldo — `GET /accounts-service/accounts/{accountId}`

Sin body. **Response: `200 OK`**

```json
{
  "id": 2,
  "cvu": "00000000000000000002",
  "alias": "lautaro.risso.dmh",
  "balance": 0.0
}
```

#### Asociar tarjeta — `POST /accounts-service/accounts/{accountId}/cards`

**Request**

```json
{ "cardNumber": "4111111111111111", "type": "DEBIT" }
```

**Response: `201 Created`**

```json
{ "id": 1, "type": "DEBIT" }
```

`type` puede ser `DEBIT` o `CREDIT`. Tarjeta duplicada o ya asociada: `409`.

#### Ingresar dinero — `POST /accounts-service/accounts/{accountId}/deposits`

Requiere una tarjeta asociada a la cuenta.

**Request**

```json
{ "cardId": 1, "amount": 10.0 }
```

**Response: `201 Created`**

```json
{
  "id": 1,
  "amount": 10.0,
  "type": "CREDIT",
  "description": "Card deposit",
  "transactionDate": "<fecha ISO-8601>",
  "balanceAfter": 10.0
}
```

El importe debe ser positivo y tener como máximo dos decimales. Importe inválido: `400`.

#### Transferir dinero — `POST /accounts-service/accounts/{accountId}/transferences`

El destino debe ser el CVU o alias de otra cuenta del sistema.

**Request**

```json
{ "destination": "bruno.cuenta.dmh", "amount": 1.0 }
```

**Response: `200 OK`**

```json
{ "message": "ok" }
```

Importe o destino inválido: `400`; saldo insuficiente: `410`.

#### Eliminar tarjeta — `DELETE /accounts-service/cards/accounts/{accountId}/cards/{cardId}`

Sin body. **Response: `200 OK`, sin cuerpo.** Tarjeta inexistente: `404`.

#### Otras operaciones

| Método y ruta, después de `/accounts-service`     | Uso                                                                          | Respuesta                      |
| ------------------------------------------------- | ---------------------------------------------------------------------------- | ------------------------------ |
| `PATCH /accounts/{accountId}`                     | Cambiar alias con `{"alias":"nuevo.alias.dmh"}`.                             | `201`, cuenta actualizada.     |
| `GET /cards/accounts/{accountId}/cards`           | Listar tarjetas.                                                             | `200`, array de `{id,type}`.   |
| `GET /accounts/{accountId}/transactions`          | Consultar los últimos cinco movimientos.                                     | `200`, array de movimientos.   |
| `GET /accounts/{accountId}/activity`              | Consultar actividad; filtros `from`, `to`, `type`, `minAmount`, `maxAmount`. | `200`, array de movimientos.   |
| `GET /accounts/{accountId}/activity/{transferId}` | Consultar un movimiento.                                                     | `200`, detalle del movimiento. |
| `GET /accounts/{accountId}/transferences`         | Consultar los últimos cinco destinatarios distintos.                         | `200`, array de `{cvu,alias}`. |

Los filtros de fecha usan `YYYY-MM-DD` y `type` admite `CREDIT` o `DEBIT`. Los errores de validación devuelven `400`; acceder a recursos de otro usuario, `403`; un JWT ausente, inválido o vencido en endpoints protegidos, `401`. Los esquemas completos están en Swagger.

## Pagos con la billetera en la Tienda

La [Tienda](https://github.com/lautarorisso/eCommerce-api), la tienda online del mismo autor, cobra con Digital Money House. La tienda es un **comercio**: tiene su propia cuenta (`tienda.online.demo`) y se autentica con su propio cliente de Keycloak (`mostrador`, client credentials).

```mermaid
sequenceDiagram
    participant C as Comprador
    participant M as Tienda
    participant D as Digital Money House
    C->>M: Confirma el pedido
    M->>D: POST /payments (token del comercio)
    D-->>M: id y link de pago
    M-->>C: Redirige al link
    C->>D: POST /payments/{id}/confirm (su cuenta)
    D->>D: Débito al comprador y crédito al comercio, en una transacción
    D-)M: Webhook firmado con el id del pago
    M->>D: GET /payments/{id}
    M->>M: Pedido pagado y stock vendido
    D-->>C: Vuelve a la tienda
```

- **Movimientos:** el comprador ve "Compra en Tienda · Pedido #12" en su actividad, y el comercio ve la venta.
- **Reembolsos:** si la tienda reembolsa un pedido, el total vuelve a la billetera como "Reembolso de Tienda · Pedido #12".
- **Compras:** `GET /accounts/{id}/purchases` lista lo comprado en comercios, con los productos y el link al pedido.
- **Webhook:** el cuerpo lleva solo el id del pago. La tienda lo vuelve a leer con sus credenciales, así que un aviso falso o repetido no cambia nada. La firma es `x-signature: ts=<segundos>,v1=<hex>`, con v1 = HMAC-SHA256(secreto, `id:{paymentId};request-id:{x-request-id};ts:{ts};`). Si la tienda no responde 2xx, se reintenta con espera creciente (30 s, 1 min, 2 min... hasta 1 h, 12 intentos).
- **Vencimiento:** un cobro pendiente vence en la fecha que pide la tienda (por defecto 30 minutos, máximo 48 horas). Pedir dos veces el cobro del mismo pedido, con el mismo importe, devuelve el mismo link.

Variables (en los dos proyectos tienen que coincidir el secreto del cliente y el del webhook; los `.env.example` ya coinciden):

| Variable                   | Qué es                                                              |
| -------------------------- | ------------------------------------------------------------------- |
| `MOSTRADOR_CLIENT_ID`      | Cliente de Keycloak de la tienda (por defecto `mostrador`).         |
| `MOSTRADOR_CLIENT_SECRET`  | Su secreto. En un servidor, `openssl rand -hex 32`.                 |
| `MOSTRADOR_WEBHOOK_URL`    | Adónde avisar. Local: `http://host.docker.internal:8090/api/payments/webhook`. |
| `MOSTRADOR_WEBHOOK_SECRET` | Secreto de la firma del webhook. En un servidor, `openssl rand -hex 32`. |
| `DMH_CHECKOUT_URL`         | Página de la billetera donde se confirma un pago (se le agrega el id). |

## Probar los endpoints con Postman

### Importar la colección

1. Postman → File → Import…
2. Seleccionar los dos archivos de `docs/postman/`:
   - `Digital-Money-House.postman_collection.json`
   - `Digital-Money-House.postman_environment.json`
3. Elegir el environment "Digital Money House — Local" (ya trae `baseUrl = http://localhost:8080`).

La colección incluye las carpetas **Registro**, **Login** y **Logout** (Sprint 1), **Sprint 2**, **Sprint 3** y **Sprint 4**. Para Sprint 1, ejecutar Registro → Login → Logout. Para Sprint 2, 3 o 4, seleccionar directamente la carpeta correspondiente y pulsar **Run**; cada una prepara sus propios datos automáticamente.

Antes de ejecutar, esperar a que el stack esté listo y los servicios estén registrados en Eureka (`http://localhost:8761`).

### Prueba manual mínima

1. Registrar dos usuarios y guardar sus respectivos `id`, `accountId`, CVU y alias.
2. Iniciar sesión con ambos y conservar sus tokens por separado.
3. Con el access token del primer usuario, consultar su cuenta, asociar una tarjeta e ingresar dinero.
4. Transferir parte del saldo al CVU o alias del segundo usuario.
5. Con cada token, verificar el saldo y la actividad de su propia cuenta. Probar también un importe superior al saldo disponible: debe responder `410` sin alterar los saldos.
6. Eliminar la tarjeta de prueba y cerrar ambas sesiones usando sus refresh tokens.

La colección y las planillas enlazadas debajo incluyen los casos completos y las validaciones de error.

## Informes de testing

- [QA SignOff — Sprints 1 a 4](docs/testing/qa-signoff.md)

### Sprint 1

- [Informe de testing exploratorio](docs/testing/sprint-1-testing-exploratorio.md)
- [Planilla de casos de prueba](docs/testing/sprint-1-testing-manual.md)

### Sprint 2

- [Planilla de casos de prueba](docs/testing/sprint-2-testing-manual.md)

### Sprint 3

- [Informe de testing exploratorio](docs/testing/sprint-3-testing-exploratorio.md)
- [Planilla de casos de prueba](docs/testing/sprint-3-testing-manual.md)

### Sprint 4

- [Informe de testing exploratorio](docs/testing/sprint-4-testing-exploratorio.md)
- [Planilla de casos de prueba](docs/testing/sprint-4-testing-manual.md)

## Testing automatizado

Sprint 1 (Postman):

```bash
postman collection run docs/postman/Digital-Money-House.postman_collection.json -e docs/postman/Digital-Money-House.postman_environment.json -i "Registro" -i "Login" -i "Logout" --no-report-events
```

Sprint 2:

```bash
./mvnw -pl services/api-gateway -am -Dsurefire.failIfNoSpecifiedTests=false -Dtest=Sprint2SmokeIT -Ddmh.baseUrl=http://localhost:8080 test
```

Sprint 3:

```bash
./mvnw -pl services/api-gateway -am -Dsurefire.failIfNoSpecifiedTests=false -Dtest=Sprint3ActivityIT -Ddmh.baseUrl=http://localhost:8080 test
```

Sprint 4 (Postman):

```bash
postman collection run docs/postman/Digital-Money-House.postman_collection.json -e docs/postman/Digital-Money-House.postman_environment.json -i "Sprint 4" --no-report-events
```

Para los tests de los módulos, con Java 21 instalado:

```bash
./mvnw test
```

Las pruebas de API de Sprint 2 y 3 y la colección de Postman requieren el stack levantado. Para los comandos `postman`, instalar Postman CLI. El alcance incluye registro y autenticación, cuentas, tarjetas, depósitos, actividad y transferencias, con escenarios exitosos y de error; los resultados están en los informes de testing.

## Decisiones técnicas

- **Keycloak y JWT:** se delegan las credenciales y la emisión de tokens para evitar implementar y mantener un sistema de autenticación propio. Los JWT permiten validar el acceso en el gateway y los servicios; la autorización sobre cada recurso se verifica con su propietario.
- **Transferencias dentro de `account-service`:** cuentas, saldos y movimientos pertenecen al mismo dominio. Mantenerlos juntos permite actualizar ambos saldos y registrar débito y crédito en una única transacción: si falla, se revierte toda la operación. Un `transaction-service` con datos propios exigiría coordinación entre servicios y mecanismos adicionales de consistencia. Para el alcance actual del proyecto, esta separación no nos da beneficios suficientes que justifiquen esa complejidad, ya que no se requiere desplegar ni escalar las transferencias de forma independiente.
- **Feign y compensación del registro:** la comunicación síncrona permite devolver los datos de la cuenta en el registro. Compartir MySQL no hace que ambos servicios compartan una transacción. Si falla el guardado local, se intenta eliminar la identidad creada en Keycloak; ante un rechazo definitivo de la creación de cuenta, se intenta eliminar también el usuario local. Los mensajes informan que la limpieza fue intentada, sin prometer una reversión completa.
- **Creación idempotente de cuenta:** repetir la solicitud con el mismo `userId` y `ownerSub` devuelve la cuenta existente sin regenerar CVU ni alias; otra identidad se rechaza. La restricción única por usuario evita duplicados concurrentes y, ante una colisión, se consulta la cuenta después de revertir la transacción fallida. Esto permite repetir una vez la llamada Feign cuando no se conoce el resultado. Si tampoco se confirma en el segundo intento, se conservan usuario e identidad para no dejar una cuenta sin su propietario; la recuperación posterior es manual, sin procesos automáticos.
- **Transacciones y bloqueos:** los saldos se calculan en el servidor para no confiar en valores enviados por el cliente. Las transacciones evitan cambios parciales y los bloqueos protegen las cuentas ante transferencias concurrentes. Bloquearlas en orden de ID reduce el riesgo de interbloqueos, a costa de que las operaciones sobre una misma cuenta deban esperar.
- **Variables de entorno y volúmenes:** separar las credenciales del código permite configurar cada entorno sin modificar la aplicación. Los volúmenes evitan perder datos al recrear contenedores; no reemplazan una copia de seguridad.
- **Logs básicos:** se utiliza la salida de consola existente para facilitar el diagnóstico sin incorporar una plataforma de monitoreo para este alcance. Se registran operaciones exitosas después de completarse y se excluyen contraseñas, tokens y datos de tarjetas.

## Problemas encontrados y soluciones aplicadas

| Problema encontrado                                                                                        | Cómo se resolvió                                                                                                                                                                           |
| ---------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| El registro aceptaba contraseñas de un solo carácter.                                                      | Se incorporó la validación de longitud de 8 a 64 caracteres; las solicitudes fuera de ese rango responden `400`.                                                                           |
| Un JSON malformado devolvía `500`.                                                                         | Se agregó un manejo específico de errores de lectura del body para devolver `400` con un mensaje claro.                                                                                    |
| Los caracteres de nombre o apellido rechazados por Keycloak provocaban `500`.                              | Se tradujo el rechazo del proveedor a una respuesta `400` que identifica el campo inválido.                                                                                                |
| El logout respondía `200` sin token o con un refresh token inválido.                                       | Se exigió el refresh token y se propagó el rechazo de Keycloak como `400`, en lugar de informar un cierre exitoso.                                                                         |
| Un fallo al guardar el usuario después de crear su identidad no intentaba compensar Keycloak.              | Se agregó el intento de eliminar la identidad y se informa que la compensación fue intentada, sin garantizar una reversión completa.                                                       |
| Una respuesta perdida al crear la cuenta podía disparar el borrado del usuario aunque la cuenta existiera. | Se hizo idempotente la creación y se repite la misma solicitud una vez. Si el resultado sigue incierto, se conservan usuario e identidad para reconciliación manual; no se borra a ciegas. |

## Producción

Nadie necesita desplegarlo para probarlo, pero queda listo por si hace falta una demo online. `docker-compose.prod.yml` pone Keycloak en modo producción, no publica puertos (entra por un Cloudflare Tunnel), limita los pedidos por IP en nginx, acota la memoria de cada JVM, rota los logs y activa el perfil `prod` de Spring (`application-prod.yaml`: logs en JSON, sin SQL en los logs, pools chicos). Exige secretos propios en `.env.production`. La guía, para la billetera y la Tienda en un mismo servidor, está en [deploy/README.md](deploy/README.md).

## Autor

[lautarorisso](https://github.com/lautarorisso)

## Notas

- Los datos persisten en volúmenes Docker: se conservan con `docker compose down` y se borran solo con `docker compose down -v`.
- Detener el stack: `docker compose down`.

## Licencia

[MIT](LICENSE)
