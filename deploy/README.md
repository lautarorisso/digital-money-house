# Poner la billetera y la Tienda en producción (gratis)

Esta guía deja los dos proyectos andando en un solo servidor gratuito de **Oracle Cloud Always Free**. Cloudflare los publica con HTTPS a través de un **Cloudflare Tunnel**. Al final vas a tener dos direcciones, por ejemplo `https://billetera.tudominio.com` y `https://tienda.tudominio.com`.

Cómo queda armado:

```
Internet ──HTTPS──> Cloudflare ──túnel──> servidor de Oracle
                                          ├─ billetera: cloudflared → frontend (nginx) → gateway → servicios, Keycloak, MySQL
                                          └─ tienda:    cloudflared → app (Spring + Astro) → Postgres
                                             red "apps-shared": la Tienda habla con el gateway y Keycloak,
                                             y la billetera le manda los avisos de pago a la Tienda
```

El servidor no abre ningún puerto a internet, salvo SSH. Cada `cloudflared` sale hacia Cloudflare y por ahí entran las visitas. MySQL, Postgres, Keycloak y Eureka quedan en redes internas de Docker.

**Si Oracle no tiene capacidad** (pasa seguido con las máquinas Ampere gratuitas), sirve cualquier VPS con Ubuntu, 4 núcleos y 8 GB de RAM, como Hetzner CX33 o Contabo Cloud VPS S, por unos US$ 8 a 10 por mes. Salteá el paso 1, creá el servidor en ese proveedor con tu clave SSH y seguí desde el paso 2: lo demás es igual, porque nada depende de Oracle. Con 4 GB los dos proyectos entran justos.

Los dos proyectos arrancan con el perfil `prod` de Spring: logs en JSON, sin SQL en los logs y pools de conexiones chicos. Para leerlos como texto mientras probás (con `sudo apt install jq`): `docker compose logs -f --no-log-prefix account-service | jq -rR 'fromjson? | ."@timestamp" + " " + ."log.level" + " " + .message'`.

## Lo que necesitás

- Una cuenta de Oracle Cloud. Pide tarjeta para verificar identidad, pero el plan Always Free no cobra.
- Un dominio con los DNS en Cloudflare (la cuenta de Cloudflare es gratis). El túnel con nombre fijo necesita un dominio propio: los subdominios gratuitos tipo DuckDNS no sirven acá. Un `.com` cuesta unos pocos dólares al año, y Cloudflare Registrar lo vende al costo.
- Una clave SSH en tu computadora (`ssh-keygen -t ed25519` si no tenés una).

## 1. Crear el servidor en Oracle Cloud

1. Creá la cuenta en [cloud.oracle.com/free](https://cloud.oracle.com/free). La **región principal** se elige al registrarte y después no se cambia. Si una región muestra "Out of host capacity" al crear la máquina, probá más tarde o en otro momento del día.
2. Menú **Compute → Instances → Create instance**:
   - **Image:** Canonical Ubuntu 24.04 (la versión para ARM, *aarch64*).
   - **Shape:** Ampere → `VM.Standard.A1.Flex` con **2 OCPU y 12 GB** de memoria. Es todo el plan gratuito actual; no pidas más, porque al vencer la prueba de 30 días Oracle desactiva las instancias A1 que se pasen del límite.
   - **Boot volume:** 100 GB alcanza (el plan gratuito permite hasta 200 GB en total).
   - **SSH keys:** subí tu clave pública (`~/.ssh/id_ed25519.pub`).
   - No abras puertos en la red de Oracle: con SSH (22), que viene abierto, alcanza.
3. Cuando esté *Running*, copiá la **IP pública** y entrá:

   ```bash
   ssh ubuntu@IP_DEL_SERVIDOR
   ```

## 2. Preparar el servidor

```bash
# Docker y Docker Compose
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker ubuntu
exit   # volvé a entrar por SSH para que tome el grupo "docker"
```

```bash
# 4 GB de swap: un margen por si algún proceso Java se pasa durante el build o el arranque
sudo fallocate -l 4G /swapfile && sudo chmod 600 /swapfile
sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab

# La red que comparten los dos proyectos
docker network create apps-shared

git clone https://github.com/lautarorisso/digital-money-house.git
git clone https://github.com/lautarorisso/eCommerce-api.git
```

## 3. Crear los dos túneles en Cloudflare

Con tu dominio ya agregado en Cloudflare, entrá a **Zero Trust → Networks → Tunnels** (el nombre del menú puede variar un poco) y creá dos túneles de tipo *Cloudflared*:

| Túnel | Public hostname | Service |
|---|---|---|
| `billetera` | `billetera.tudominio.com` | `HTTP` → `frontend:80` |
| `tienda` | `tienda.tudominio.com` | `HTTP` → `app:8080` |

Al crear cada túnel, Cloudflare muestra un comando de instalación con un **token** largo (lo que sigue a `--token`). Copiá el token de cada uno: no hace falta instalar nada a mano, porque el contenedor `cloudflared` de cada proyecto lo usa.

## 4. Generar los secretos

En el servidor, este bloque genera todos los secretos y los imprime listos para pegar. Los dos que comparten los proyectos salen una sola vez:

```bash
s() { openssl rand -hex 32; }
CLIENT=$(s); WEBHOOK=$(s)
echo "--- billetera (.env.production) ---"
echo "MYSQL_ROOT_PASSWORD=$(s)"; echo "MYSQL_PASSWORD=$(s)"
echo "KEYCLOAK_ADMIN_PASSWORD=$(s)"; echo "KEYCLOAK_BACKEND_CLIENT_SECRET=$(s)"
echo "MOSTRADOR_CLIENT_SECRET=$CLIENT"; echo "MOSTRADOR_WEBHOOK_SECRET=$WEBHOOK"
echo "--- tienda (.env.production) ---"
echo "DB_PASSWORD=$(s)"; echo "JWT_SECRET=$(s)"
echo "DMH_CLIENT_SECRET=$CLIENT"; echo "DMH_WEBHOOK_SECRET=$WEBHOOK"
```

Guardalos en un gestor de contraseñas: si los perdés, no se recuperan.

## 5. Configurar y levantar la billetera

```bash
cd ~/digital-money-house
cp .env.production.example .env.production
nano .env.production
```

Completá los secretos del paso 4, `CLOUDFLARE_TUNNEL_TOKEN` con el token del túnel `billetera`, y cambiá `tienda.example.com` y `billetera.example.com` por tus dominios. Después:

```bash
docker compose -f docker-compose.yml -f docker-compose.prod.yml --env-file .env.production up -d --build
```

El primer build tarda (con 2 núcleos, entre 15 y 25 minutos). Cuando termine, mirá que todo quede *healthy* o *running*:

```bash
docker compose -f docker-compose.yml -f docker-compose.prod.yml --env-file .env.production ps
```

Keycloak tarda uno o dos minutos más en arrancar la primera vez, porque crea sus tablas en MySQL e importa el realm. Si `users-service` se reinicia un par de veces mientras tanto, es normal: espera a Keycloak.

## 6. Configurar y levantar la Tienda

```bash
cd ~/eCommerce-api
cp .env.production.example .env.production
nano .env.production
```

Completá los secretos del paso 4 (`DMH_CLIENT_SECRET` y `DMH_WEBHOOK_SECRET` iguales a los de la billetera), el token del túnel `tienda` y tus dominios. Después:

```bash
docker compose -f docker-compose.yml -f docker-compose.prod.yml --env-file .env.production up -d --build
```

## 7. Probar

Abrí `https://tienda.tudominio.com` y hacé el recorrido completo: agregar al carrito, confirmar, pagar con la billetera, volver a la Tienda, entrar como Admin y despachar, marcar entregado, pedir la devolución como cliente, aprobarla y recibirla. Al final, el reembolso tiene que aparecer en la billetera del cliente.

Si algo falla, los logs dicen por qué:

```bash
docker logs -f --tail 100 account-service-digital-money-house   # pagos y webhook
docker logs -f --tail 100 ecommerce-api-app-1                   # la Tienda
docker stats --no-stream                                        # memoria de cada contenedor
```

## Actualizar

Cuando mergeás cambios, en el servidor:

```bash
cd ~/digital-money-house && git pull && docker compose -f docker-compose.yml -f docker-compose.prod.yml --env-file .env.production up -d --build
cd ~/eCommerce-api && git pull && docker compose -f docker-compose.yml -f docker-compose.prod.yml --env-file .env.production up -d --build
```

Para no escribir tanto, podés crear un alias, por ejemplo `alias prod='docker compose -f docker-compose.yml -f docker-compose.prod.yml --env-file .env.production'`, y usar `prod up -d --build`.

## Problemas comunes

- **Cloudflare muestra el error 502 o 1033:** el servicio todavía está arrancando, o el *Service* del túnel está mal escrito (`frontend:80` y `app:8080`, con `HTTP`, no `HTTPS`).
- **"No pudimos preparar tu billetera":** casi siempre es Keycloak arrancando. Esperá un par de minutos y recargá.
- **Los pagos quedan pendientes:** revisá que los secretos compartidos sean iguales en los dos `.env.production` y que la red `apps-shared` exista (`docker network ls`).
- **"Hiciste muchos pedidos seguidos":** nginx limita por IP la creación de billeteras (unas 5 seguidas y después 2 por minuto) y los ingresos. Es a propósito, para que un script no llene Keycloak de usuarios.

## Consola de administración de Keycloak (opcional)

No está publicada, y para la demo no hace falta. Si la necesitás, buscá la IP interna del contenedor y abrí un túnel SSH desde tu computadora:

```bash
# en el servidor
docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}' keycloak-digital-money-house
# en tu computadora (usá la primera IP que mostró el comando anterior)
ssh -L 8081:IP_DEL_CONTENEDOR:8081 ubuntu@IP_DEL_SERVIDOR
```

Como Keycloak se presenta como `http://keycloak:8081`, agregá `127.0.0.1 keycloak` a tu archivo `hosts` y abrí `http://keycloak:8081/admin`. El usuario es `KEYCLOAK_ADMIN` con la contraseña de tu `.env.production`.
