#!/bin/sh
# Runs once, when MySQL starts with an empty volume: Keycloak gets its own database, owned by the app user.
set -e
mysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
CREATE DATABASE IF NOT EXISTS keycloak CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
GRANT ALL PRIVILEGES ON keycloak.* TO '$MYSQL_USER'@'%';
FLUSH PRIVILEGES;
SQL
