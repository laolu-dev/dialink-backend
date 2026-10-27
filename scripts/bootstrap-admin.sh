#!/usr/bin/env bash
#
# Creates the first ADMIN account in a deployed environment's database. Only an admin
# can create admins, so the very first one has to come from here. Does nothing if any
# admin already exists.
#
#   scripts/bootstrap-admin.sh
#
# Runs the app once on this machine, with no web server, connected as the restricted
# app role (dialink_app). It creates the admin and exits. Nothing is deployed or changed
# on Vercel, and the admin password is only ever passed through the environment of this
# one process. Requires JDK 21 (JAVA_HOME) and the same values as setup-environment.sh.

set -euo pipefail
cd "$(dirname "$0")/.."

# Find a JDK 21 before asking for any secrets: the build refuses other versions.
java_major() { "$1/bin/java" -version 2>&1 | sed -nE '1s/.*version "([0-9]+).*/\1/p'; }
if [[ -z "${JAVA_HOME:-}" || "$(java_major "$JAVA_HOME")" != "21" ]]; then
  JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null || true)"
  [[ -n "$JAVA_HOME" ]] || { echo "Error: JDK 21 not found. Install one or set JAVA_HOME to it." >&2; exit 1; }
  export JAVA_HOME
fi

# Answers come from the terminal (SETUP_INPUT is only for testing the script).
exec 3<"${SETUP_INPUT:-/dev/tty}"

ask_secret() { local v; read -r -s -u 3 -p "$1: " v; echo >&2; [[ -n "$v" ]] || { echo "Error: value required." >&2; exit 1; }; printf '%s' "$v"; }
ask_plain()  { local v; read -r -u 3 -p "$1: " v; [[ -n "$v" ]] || { echo "Error: value required." >&2; exit 1; }; printf '%s' "$v"; }

parse_neon_url() {
  local re='^postgres(ql)?://([^:]+):([^@]+)@([^/:]+)(:[0-9]+)?/([^?]+)'
  [[ "$1" =~ $re ]] || { echo "Error: not a postgresql:// connection string." >&2; exit 1; }
  PG_HOST="${BASH_REMATCH[4]}${BASH_REMATCH[5]}"; PG_DB="${BASH_REMATCH[6]}"
}

cat >&2 <<'EOF'

Bootstrap the first admin. Secret input is hidden.
The connection string is only used for its host and database name; the app
connects as dialink_app with the password you enter next.

EOF

parse_neon_url "$(ask_secret "Neon POOLED connection string")"
APP_PASSWORD="$(ask_secret "dialink_app password")"
ADMIN_EMAIL="$(ask_plain "Admin email")"
ADMIN_FIRST_NAME="$(ask_plain "Admin first name")"
ADMIN_LAST_NAME="$(ask_plain "Admin last name")"
ADMIN_PASSWORD="$(ask_secret "Admin password (min 12 chars)")"
CONFIRM="$(ask_secret "Repeat admin password")"
[[ "$ADMIN_PASSWORD" == "$CONFIRM" ]] || { echo "Error: passwords do not match." >&2; exit 1; }
[[ ${#ADMIN_PASSWORD} -ge 12 ]] || { echo "Error: admin password must be at least 12 characters." >&2; exit 1; }
unset CONFIRM

echo >&2; echo "Starting the app once to create the admin..." >&2

# - local profile, but in-app Flyway off: the app role cannot (and must not) migrate.
# - no web server, so the process exits as soon as the bootstrap has run.
# - throwaway JWT/PHI keys: nothing is signed or encrypted during bootstrap.
output=$(SPRING_PROFILES_ACTIVE=local \
SPRING_MAIN_WEB_APPLICATION_TYPE=none \
SPRING_FLYWAY_ENABLED=false \
DB_URL="jdbc:postgresql://$PG_HOST/$PG_DB?sslmode=${PGSSLMODE:-require}" \
DB_USERNAME=dialink_app \
DB_PASSWORD="$APP_PASSWORD" \
JWT_SECRET="$(openssl rand -base64 64 | tr -d '\n')" \
PHI_ENCRYPTION_KEY="$(openssl rand -base64 32 | tr -d '\n')" \
BOOTSTRAP_ADMIN_EMAIL="$ADMIN_EMAIL" \
BOOTSTRAP_ADMIN_PASSWORD="$ADMIN_PASSWORD" \
BOOTSTRAP_ADMIN_FIRST_NAME="$ADMIN_FIRST_NAME" \
BOOTSTRAP_ADMIN_LAST_NAME="$ADMIN_LAST_NAME" \
  ./mvnw -q -B spring-boot:run 2>&1 \
  | { grep -E --line-buffered 'Bootstrapped first ADMIN|Admin bootstrap skipped|APPLICATION FAILED|ERROR' || true; } \
  | tee /dev/stderr) || true

unset APP_PASSWORD ADMIN_PASSWORD
# spring-boot:run exits 0 even when the app fails to start, so judge by the app's own log line.
if ! grep -qE 'Bootstrapped first ADMIN|Admin bootstrap skipped' <<<"$output"; then
  echo >&2; echo "Failed. No admin was created; see the errors above." >&2
  exit 1
fi
echo >&2; echo "Done. Sign in at POST /api/v1/auth/login with the admin email and password." >&2
