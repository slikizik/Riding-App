#!/usr/bin/env bash
#
# Installs the backend on a fresh Oracle Cloud "Always Free" server (Ubuntu 24.04).
# Run it from the repository folder on the server:
#
#   sudo bash deploy/oracle/setup.sh
#
# First run asks for your admin phone number and the phone numbers that may sign in
# without SMS while testing. Run it again after getting new code to update: settings
# and data are kept.
#
# What it sets up: PostgreSQL + PostGIS, Redis, Node.js 22, the API as a background
# service (restarts by itself), Caddy for HTTPS with a free certificate, firewall ports.
#
set -euo pipefail

REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
APP_DIR="${APP_DIR:-/opt/ride}"
ENV_DIR="${ENV_DIR:-/etc/ride}"
ENV_FILE="$ENV_DIR/backend.env"
RUN_USER="${RUN_USER:-ride}"
DB_NAME="${DB_NAME:-ride}"
DB_USER="${DB_USER:-ride}"
API_PORT="${API_PORT:-3000}"
# Testing only: skip background service, HTTPS and firewall (for machines without systemd)
SKIP_SERVICES="${SKIP_SERVICES:-0}"

step() { echo; echo "==> $*"; }
die() { echo "ERROR: $*" >&2; exit 1; }

[ "$(id -u)" = 0 ] || die "run with sudo: sudo bash $0"
[ -f "$REPO_DIR/backend/package.json" ] || die "can't find backend/ next to deploy/ (run from the repository)"
. /etc/os-release
[ "${VERSION_ID:-}" = "24.04" ] || echo "Warning: tested on Ubuntu 24.04, this is ${PRETTY_NAME:-unknown}"

# ---------------------------------------------------------------------------
step "Memory"
# The free 1 GB servers need swap to build the app
if [ "$(awk '/MemTotal/ {print int($2/1024)}' /proc/meminfo)" -lt 3000 ] && ! swapon --show | grep -q /swapfile; then
  if [ "$SKIP_SERVICES" = 1 ]; then
    echo "skipped (test mode)"
  else
    fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile >/dev/null && swapon /swapfile
    grep -q '^/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
    echo "added 2 GB swap"
  fi
else
  echo "ok"
fi

# ---------------------------------------------------------------------------
step "System packages"
export DEBIAN_FRONTEND=noninteractive
apt-get update -q
apt-get install -y -q curl ca-certificates gnupg git rsync openssl \
  postgresql postgresql-16-postgis-3 redis-server >/dev/null

if ! node --version 2>/dev/null | grep -q '^v22\.'; then
  echo "installing Node.js 22"
  curl -fsSL https://deb.nodesource.com/setup_22.x | bash - >/dev/null
  apt-get install -y -q nodejs >/dev/null
fi
echo "node $(node --version), $(psql --version | head -1)"

if [ "$SKIP_SERVICES" != 1 ] && ! command -v caddy >/dev/null; then
  echo "installing Caddy"
  curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/gpg.key' | gpg --dearmor --yes -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
  curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt' > /etc/apt/sources.list.d/caddy-stable.list
  apt-get update -q && apt-get install -y -q caddy >/dev/null
fi

# Start the data stores (no-ops when already running)
if [ "$SKIP_SERVICES" = 1 ]; then
  service postgresql start >/dev/null || true
  redis-cli ping >/dev/null 2>&1 || redis-server --daemonize yes >/dev/null
else
  systemctl enable --now postgresql redis-server >/dev/null
fi

# ---------------------------------------------------------------------------
step "Settings"
id "$RUN_USER" >/dev/null 2>&1 || useradd --system --home "$APP_DIR" --shell /usr/sbin/nologin "$RUN_USER"
mkdir -p "$ENV_DIR" "$APP_DIR"

if [ ! -f "$ENV_FILE" ]; then
  echo "First-time setup."
  ADMIN_PHONE="${ADMIN_PHONE:-}"
  TEST_PHONES="${TEST_PHONES:-}"
  [ -n "$ADMIN_PHONE" ] || read -r -p "Your mobile number (becomes the admin), e.g. 71234567: " ADMIN_PHONE
  [ -n "$TEST_PHONES" ] || read -r -p "Numbers that may sign in without SMS while testing, comma-separated (include yours): " TEST_PHONES
  [ -n "$ADMIN_PHONE" ] && [ -n "$TEST_PHONES" ] || die "both answers are needed"
  # Phone numbers may be typed with spaces ("71 234 567, 72 345 678")
  ADMIN_PHONE="${ADMIN_PHONE//[[:space:]]/}"
  TEST_PHONES="${TEST_PHONES//[[:space:]]/}"

  DB_PASS="$(openssl rand -hex 16)"
  TEST_CODE="$(shuf -i 100000-999999 -n 1)"
  cat > "$ENV_FILE" <<EOF
# Backend settings. Edit, then: sudo systemctl restart ride-api
NODE_ENV=production
PORT=$API_PORT
TZ=Africa/Gaborone
LOG_LEVEL=info
CORS_ORIGIN=*

DATABASE_URL=postgres://$DB_USER:$DB_PASS@localhost:5432/$DB_NAME
REDIS_URL=redis://localhost:6379
JWT_SECRET=$(openssl rand -hex 32)

DEFAULT_COUNTRY=BW
CURRENCY=BWP
COMMISSION_PERCENT=15

# No SMS provider yet: only TEST_PHONES can sign in, with TEST_OTP_CODE.
# When you have one, set SMS_PROVIDER=twilio or africastalking plus its keys.
SMS_PROVIDER=console
TEST_PHONES="$TEST_PHONES"
TEST_OTP_CODE=$TEST_CODE

ROUTING_PROVIDER=haversine

ADMIN_PHONE="$ADMIN_PHONE"
EOF
  chown root:"$RUN_USER" "$ENV_FILE"
  chmod 640 "$ENV_FILE"
  NEW_DB_PASS="$DB_PASS"
  echo "saved $ENV_FILE"
else
  echo "keeping existing $ENV_FILE"
  NEW_DB_PASS=""
fi

# ---------------------------------------------------------------------------
step "Database"
pg() { (cd / && sudo -u postgres psql -v ON_ERROR_STOP=1 -qtA "$@"); }
if [ -n "$NEW_DB_PASS" ]; then
  if [ "$(pg -c "SELECT 1 FROM pg_roles WHERE rolname='$DB_USER'")" = 1 ]; then
    pg -c "ALTER ROLE $DB_USER LOGIN PASSWORD '$NEW_DB_PASS'"
  else
    pg -c "CREATE ROLE $DB_USER LOGIN PASSWORD '$NEW_DB_PASS'"
  fi
fi
if [ "$(pg -c "SELECT 1 FROM pg_database WHERE datname='$DB_NAME'")" != 1 ]; then
  pg -c "CREATE DATABASE $DB_NAME OWNER $DB_USER"
fi
# PostGIS needs a superuser to install; the app's migrations then find it in place
pg -d "$DB_NAME" -c "CREATE EXTENSION IF NOT EXISTS postgis; CREATE EXTENSION IF NOT EXISTS pgcrypto;"
echo "ok"

# ---------------------------------------------------------------------------
step "Building the API"
rsync -a --delete --exclude node_modules --exclude dist --exclude .env --exclude dump.rdb \
  "$REPO_DIR/backend/" "$APP_DIR/backend/"
chown -R "$RUN_USER":"$RUN_USER" "$APP_DIR"
as_app() { (cd "$APP_DIR/backend" && sudo -u "$RUN_USER" HOME="$APP_DIR" bash -c "$1"); }
with_env() { as_app "set -a; . '$ENV_FILE'; set +a; $1"; }
as_app "npm ci --no-audit --no-fund --loglevel=error && npm run build --silent"

step "Database tables"
with_env "node dist/src/migrate.js"
ADMIN_PHONE_SAVED="$(grep '^ADMIN_PHONE=' "$ENV_FILE" | cut -d= -f2- | tr -d '"')"
[ -n "$ADMIN_PHONE_SAVED" ] && with_env "node dist/scripts/create-admin.js '$ADMIN_PHONE_SAVED' Admin"

if [ "$SKIP_SERVICES" = 1 ]; then
  step "Done (test mode: start it with node dist/src/server.js)"
  exit 0
fi

# ---------------------------------------------------------------------------
step "Background service"
cat > /etc/systemd/system/ride-api.service <<EOF
[Unit]
Description=Ride-hailing API
After=network-online.target postgresql.service redis-server.service
Wants=network-online.target

[Service]
User=$RUN_USER
WorkingDirectory=$APP_DIR/backend
EnvironmentFile=$ENV_FILE
ExecStartPre=/usr/bin/node dist/src/migrate.js
ExecStart=/usr/bin/node dist/src/server.js
Restart=always
RestartSec=3

[Install]
WantedBy=multi-user.target
EOF
systemctl daemon-reload
systemctl enable ride-api >/dev/null
systemctl restart ride-api

# ---------------------------------------------------------------------------
step "Firewall (ports 80 and 443)"
# Oracle's Ubuntu image blocks everything except SSH in iptables
for port in 80 443; do
  iptables -C INPUT -p tcp --dport "$port" -j ACCEPT 2>/dev/null || iptables -I INPUT 1 -p tcp --dport "$port" -j ACCEPT
done
if command -v netfilter-persistent >/dev/null; then netfilter-persistent save >/dev/null 2>&1 || true; fi
echo "ok (also open them in Oracle's Security List: see deploy/oracle/README.md)"

# ---------------------------------------------------------------------------
step "HTTPS"
PUBLIC_IP="$(curl -fsS --max-time 10 https://api.ipify.org || curl -fsS --max-time 10 https://ifconfig.me || true)"
[ -n "$PUBLIC_IP" ] || die "couldn't find this server's public IP address"
# Free hostname that points at the IP (no domain needed); set DOMAIN to use your own
HOST="${DOMAIN:-${PUBLIC_IP//./-}.sslip.io}"
cat > /etc/caddy/Caddyfile <<EOF
$HOST {
	encode gzip
	reverse_proxy localhost:$API_PORT
}
EOF
systemctl enable caddy >/dev/null
systemctl restart caddy

step "Checking"
ok=0
for i in $(seq 1 30); do
  if curl -fsS --max-time 5 "http://localhost:$API_PORT/health" >/dev/null 2>&1; then ok=1; break; fi
  sleep 2
done
[ "$ok" = 1 ] || { journalctl -u ride-api -n 30 --no-pager; die "the API didn't start (log above)"; }
echo "API is running"

https_ok=0
for i in $(seq 1 20); do
  if curl -fsS --max-time 5 "https://$HOST/health" >/dev/null 2>&1; then https_ok=1; break; fi
  sleep 3
done

TEST_CODE_SAVED="$(grep '^TEST_OTP_CODE=' "$ENV_FILE" | cut -d= -f2-)"
echo
echo "=============================================================="
if [ "$https_ok" = 1 ]; then
  echo " Server address for the app:  https://$HOST"
else
  echo " The API runs, but https://$HOST isn't reachable yet."
  echo " Usually ports 80/443 aren't open in Oracle's Security List"
  echo " (see deploy/oracle/README.md). Then run this script again."
fi
echo " Test numbers sign in with code:  $TEST_CODE_SAVED"
echo " Settings:  $ENV_FILE     Logs:  journalctl -u ride-api -f"
echo "=============================================================="
