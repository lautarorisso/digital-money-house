#!/bin/sh
# Writes config.js when the container starts, so the store's address is a setting and not a rebuild.
url=$(printf '%s' "${MOSTRADOR_URL:-}" | tr -d "'\"\\\\<>\n ")
cat > /usr/share/nginx/html/config.js <<CONF
// Generated at start-up from MOSTRADOR_URL. Empty apiBase means this same origin (nginx proxies the gateway).
window.DMH_CONFIG = { apiBase: '', mostradorUrl: '${url}' };
CONF
