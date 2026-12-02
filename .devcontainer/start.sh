#!/usr/bin/env bash
#
# Starts the backend inside a GitHub Codespace and prints the address for the apps.
#
#   bash .devcontainer/start.sh
#
# The first time, it asks for your mobile number (admin) and the numbers that may sign in
# without SMS. After that it runs by itself whenever the codespace starts.
#
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../backend"
ENV_FILE=.env
PORT="${PORT:-3000}"
LOG=/tmp/ride-api.log
BACKGROUND=0
[ "${1:-}" = "--background" ] && BACKGROUND=1

if [ ! -f "$ENV_FILE" ] || ! grep -q '^TEST_PHONES=' "$ENV_FILE"; then
  if [ "$BACKGROUND" = 1 ]; then
    echo "Backend not set up yet. In the terminal, run:  bash .devcontainer/start.sh"
    exit 0
  fi
  echo "First-time setup."
  read -r -p "Your mobile number (becomes the admin), e.g. 71234567: " ADMIN_PHONE
  read -r -p "Numbers that may sign in without SMS, comma-separated (include yours): " TEST_PHONES
  ADMIN_PHONE="${ADMIN_PHONE//[[:space:]]/}"
  TEST_PHONES="${TEST_PHONES//[[:space:]]/}"
  [ -n "$ADMIN_PHONE" ] && [ -n "$TEST_PHONES" ] || { echo "Both answers are needed."; exit 1; }
  cat > "$ENV_FILE" <<EOF
# Backend settings for this codespace (not committed). Edit, then run: bash .devcontainer/start.sh
NODE_ENV=production
PORT=$PORT
TZ=Africa/Gaborone
DATABASE_URL=${DATABASE_URL:-postgres://ride:ride@db:5432/ride}
REDIS_URL=${REDIS_URL:-redis://redis:6379}
JWT_SECRET=$(node -e "console.log(require('crypto').randomBytes(32).toString('hex'))")
DEFAULT_COUNTRY=BW
CURRENCY=BWP
COMMISSION_PERCENT=15
# No SMS provider: TEST_PHONES sign in with TEST_OTP_CODE. Codes for other numbers
# are printed in the log ($LOG).
SMS_PROVIDER=console
TEST_PHONES="$TEST_PHONES"
TEST_OTP_CODE=$(shuf -i 100000-999999 -n 1)
ROUTING_PROVIDER=osrm
OSRM_URL=https://router.project-osrm.org
ADMIN_PHONE="$ADMIN_PHONE"
EOF
  echo "Saved backend/.env"
fi

# Settings added in later versions, filled in for codespaces set up before them
if grep -q '^ROUTING_PROVIDER=haversine' "$ENV_FILE"; then
  # Road routes and road distances from the free public OSRM server (fine for testing)
  sed -i 's#^ROUTING_PROVIDER=haversine#ROUTING_PROVIDER=osrm\nOSRM_URL=https://router.project-osrm.org#' "$ENV_FILE"
  echo "Switched on road routes (OSRM)"
fi
if [ -f firebase-service-account.json ] && ! grep -q '^FCM_SERVICE_ACCOUNT=' "$ENV_FILE"; then
  echo "FCM_SERVICE_ACCOUNT=firebase-service-account.json" >> "$ENV_FILE"
  echo "Switched on push notifications (found backend/firebase-service-account.json)"
fi

set -a; . "./$ENV_FILE"; set +a

# Install and build when the code changed (e.g. after git pull)
if [ ! -d node_modules ] || [ package-lock.json -nt node_modules/.package-lock.json ]; then
  echo "Installing libraries..."
  npm ci --no-audit --no-fund --loglevel=error
fi
if [ ! -f dist/src/server.js ] || [ -n "$(find src scripts package.json -newer dist/src/server.js -print -quit)" ]; then
  echo "Building..."
  npm run build --silent
fi

echo "Waiting for the database..."
for i in $(seq 1 30); do
  if node dist/src/migrate.js >/tmp/ride-migrate.log 2>&1; then break; fi
  [ "$i" = 30 ] && { cat /tmp/ride-migrate.log; echo "Database didn't start."; exit 1; }
  sleep 2
done
node dist/scripts/create-admin.js "$ADMIN_PHONE" Admin

# Restart the API in the background
pkill -f "node dist/src/server.js" 2>/dev/null || true
sleep 1
nohup node dist/src/server.js >"$LOG" 2>&1 &
for i in $(seq 1 30); do
  curl -fsS "http://localhost:$PORT/health" >/dev/null 2>&1 && break
  [ "$i" = 30 ] && { tail -30 "$LOG"; echo "The API didn't start (log above)."; exit 1; }
  sleep 1
done

# The phones need to reach the API without signing in to GitHub
if [ -n "${CODESPACE_NAME:-}" ]; then
  if gh codespace ports visibility "$PORT:public" -c "$CODESPACE_NAME" >/dev/null 2>&1; then
    PUBLIC_NOTE=""
  else
    PUBLIC_NOTE=" Open the PORTS tab, right-click port $PORT, Port Visibility, Public."
  fi
  URL="https://$CODESPACE_NAME-$PORT.${GITHUB_CODESPACES_PORT_FORWARDING_DOMAIN:-app.github.dev}"
else
  PUBLIC_NOTE=""
  URL="http://localhost:$PORT"
fi

echo
echo "=============================================================="
echo " Server address for the apps:  $URL"
[ -n "$PUBLIC_NOTE" ] && echo " Make it reachable:$PUBLIC_NOTE"
echo " Admin website:  $URL/admin"
echo " Test numbers sign in with code:  $TEST_OTP_CODE"
if [ -n "${FCM_SERVICE_ACCOUNT:-}" ]; then echo " Push notifications: on"; else echo " Push notifications: off (see .devcontainer/README.md)"; fi
echo " Log (codes for other numbers too):  tail -f $LOG"
echo "=============================================================="
