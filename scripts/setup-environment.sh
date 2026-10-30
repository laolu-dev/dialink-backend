#!/usr/bin/env bash
#
# One-time setup of a deployed Dialink environment (see docs/DEPLOYMENT.md).
#
#   scripts/setup-environment.sh dev
#   scripts/setup-environment.sh production     # only once prod is funded (BAAs signed)
#
# Writes:
#   - the Vercel project's runtime variables (app role only, never the owner)
#   - GitHub environment secrets for the environment (owner role, for migrations)
#
# Every secret is read with hidden input and passed to the CLIs on stdin, so nothing
# is echoed, stored in shell history, written to disk, or put on a command line.
# Prerequisites: `npx vercel@62.1.0 login` and `gh auth login` already done, and the
# GitHub environment (dev / production) created (docs/DEPLOYMENT.md).
#
# DRY_RUN=1 prints what would be set (values redacted) without calling Vercel or GitHub.
# GITHUB_ONLY=1 writes only the GitHub secrets and leaves Vercel (and its keys) untouched,
# for moving an environment that already runs to a new CI.
# Requires bash 3.2+ (macOS default) and openssl.

set -euo pipefail

ENVIRONMENT="${1:-}"
case "$ENVIRONMENT" in
  dev)        VERCEL_PROJECT=dialink-backend-dev;  SPRING_PROFILE=dev ;;
  production) VERCEL_PROJECT=dialink-backend-prod; SPRING_PROFILE=prod ;;
  *) echo "Usage: $0 dev|production" >&2; exit 2 ;;
esac

VERCEL_CLI=(npx -y vercel@62.1.0)
APP_ROLE=dialink_app
DRY_RUN="${DRY_RUN:-0}"
GITHUB_ONLY="${GITHUB_ONLY:-0}"
GITHUB_REPO=laolu-dev/dialink-backend
CI_SECRETS=(FLYWAY_URL FLYWAY_USER FLYWAY_PASSWORD FLYWAY_PLACEHOLDERS_APP_DB_ROLE
            VERCEL_TOKEN VERCEL_ORG_ID VERCEL_PROJECT_ID)

# Answers come from the terminal (SETUP_INPUT is only for testing the script).
exec 3<"${SETUP_INPUT:-/dev/tty}"

# --- input helpers -------------------------------------------------------------

ask_secret() {   # ask_secret "Prompt" -> value on stdout, typing hidden
  local value
  read -r -s -u 3 -p "$1: " value; echo >&2
  [[ -n "$value" ]] || { echo "Error: value required." >&2; exit 1; }
  printf '%s' "$value"
}

ask_plain() {    # ask_plain "Prompt" -> value on stdout, typing visible (non-secret ids)
  local value
  read -r -u 3 -p "$1: " value
  [[ -n "$value" ]] || { echo "Error: value required." >&2; exit 1; }
  printf '%s' "$value"
}

# Parses a Neon connection string: postgresql://user:password@host/db?params
# Sets PG_USER, PG_PASSWORD, PG_HOST, PG_DB.
parse_neon_url() {
  local re='^postgres(ql)?://([^:]+):([^@]+)@([^/:]+)(:[0-9]+)?/([^?]+)'
  [[ "$1" =~ $re ]] || { echo "Error: not a postgresql:// connection string." >&2; exit 1; }
  PG_USER="${BASH_REMATCH[2]}"; PG_PASSWORD="${BASH_REMATCH[3]}"
  PG_HOST="${BASH_REMATCH[4]}"; PG_DB="${BASH_REMATCH[6]}"
}

jdbc_url() { printf 'jdbc:postgresql://%s/%s?sslmode=require' "$1" "$2"; }

# --- writers -------------------------------------------------------------------

vercel_env() {   # vercel_env NAME VALUE sensitive|plain
  local flag=--sensitive; [[ "$3" == plain ]] && flag=--no-sensitive
  if [[ "$DRY_RUN" == 1 ]]; then echo "  [vercel:$VERCEL_PROJECT] $1 ($3)"; return; fi
  printf '%s' "$2" | "${VERCEL_CLI[@]}" env add "$1" production \
    --project "$VERCEL_PROJECT" "$flag" --force --yes >/dev/null
  echo "  ✓ Vercel $VERCEL_PROJECT: $1"
}

github_secret() {   # github_secret NAME VALUE (stored in the GitHub environment $ENVIRONMENT)
  if [[ "$DRY_RUN" == 1 ]]; then echo "  [github:$ENVIRONMENT] $1"; return; fi
  printf '%s' "$2" | gh secret set "$1" --env "$ENVIRONMENT" --repo "$GITHUB_REPO" >/dev/null
  echo "  ✓ GitHub [$ENVIRONMENT]: $1"
}

# --- collect -------------------------------------------------------------------

# Fail before asking for anything if the GitHub environment is missing.
if [[ "$DRY_RUN" != 1 ]] && ! gh api "repos/$GITHUB_REPO/environments/$ENVIRONMENT" >/dev/null 2>&1; then
  echo "Error: GitHub environment '$ENVIRONMENT' not found in $GITHUB_REPO (docs/DEPLOYMENT.md, step 3)." >&2
  exit 1
fi

cat >&2 <<EOF

Setting up the "$ENVIRONMENT" environment (Vercel project: $VERCEL_PROJECT).
Paste values when asked; secret input is hidden. Get them from:
  Neon   -> project -> Connect -> role neondb_owner (toggle "Connection pooling")
  Vercel -> $VERCEL_PROJECT -> Settings -> General -> Project ID
  Vercel -> Account Settings -> Tokens (a token scoped to the team, with an expiry)
  Vercel -> Team Settings -> General -> Team ID

EOF

parse_neon_url "$(ask_secret "Neon DIRECT connection string (pooling OFF)")"
DIRECT_HOST=$PG_HOST; DB_NAME=$PG_DB; OWNER_USER=$PG_USER; OWNER_PASSWORD=$PG_PASSWORD
[[ "$DIRECT_HOST" != *-pooler.* ]] || { echo "Error: that is the pooled string; turn pooling OFF." >&2; exit 1; }

if [[ "$GITHUB_ONLY" != 1 ]]; then
  parse_neon_url "$(ask_secret "Neon POOLED connection string (pooling ON)")"
  POOLED_HOST=$PG_HOST
  [[ "$POOLED_HOST" == *-pooler.* ]] || { echo "Error: that is the direct string; turn pooling ON." >&2; exit 1; }
  [[ "$PG_DB" == "$DB_NAME" ]] || { echo "Error: the two strings point at different databases." >&2; exit 1; }
  APP_PASSWORD="$(ask_secret "Password you set for $APP_ROLE (CREATE ROLE ... PASSWORD)")"
fi

VERCEL_PROJECT_ID="$(ask_plain "Vercel Project ID for $VERCEL_PROJECT (prj_...)")"

if [[ "$GITHUB_ONLY" == 1 ]]; then
  :
elif [[ "$ENVIRONMENT" == production ]]; then
  # Prod keys must already be stored in the password manager: losing the PHI key
  # makes encrypted patient data unrecoverable.
  JWT_SECRET="$(ask_secret "Prod JWT_SECRET (from your password manager)")"
  PHI_KEY="$(ask_secret "Prod PHI_ENCRYPTION_KEY (from your password manager)")"
else
  # Dev holds synthetic data only, so its keys can be generated and never seen.
  JWT_SECRET="$(openssl rand -base64 64 | tr -d '\n')"
  PHI_KEY="$(openssl rand -base64 32 | tr -d '\n')"
fi

VERCEL_TOKEN="$(ask_secret "Vercel token (Account Settings -> Tokens)")"
VERCEL_ORG_ID="$(ask_plain "Vercel Team ID (Team Settings -> General, team_...)")"

# --- write ---------------------------------------------------------------------

if [[ "$GITHUB_ONLY" != 1 ]]; then
  echo >&2; echo "Vercel runtime variables (app role only):" >&2
  vercel_env SPRING_PROFILES_ACTIVE "$SPRING_PROFILE" plain
  vercel_env PORT 8080 plain
  vercel_env DB_URL "$(jdbc_url "$POOLED_HOST" "$DB_NAME")" sensitive
  vercel_env DB_USERNAME "$APP_ROLE" sensitive
  vercel_env DB_PASSWORD "$APP_PASSWORD" sensitive
  vercel_env JWT_SECRET "$JWT_SECRET" sensitive
  vercel_env PHI_ENCRYPTION_KEY "$PHI_KEY" sensitive
fi

echo >&2; echo "GitHub environment secrets (migrations and deploy, environment: $ENVIRONMENT):" >&2
github_secret VERCEL_PROJECT_ID "$VERCEL_PROJECT_ID"
github_secret FLYWAY_URL "$(jdbc_url "$DIRECT_HOST" "$DB_NAME")"
github_secret FLYWAY_USER "$OWNER_USER"
github_secret FLYWAY_PASSWORD "$OWNER_PASSWORD"
github_secret FLYWAY_PLACEHOLDERS_APP_DB_ROLE "$APP_ROLE"

github_secret VERCEL_TOKEN "$VERCEL_TOKEN"
github_secret VERCEL_ORG_ID "$VERCEL_ORG_ID"

unset OWNER_PASSWORD APP_PASSWORD JWT_SECRET PHI_KEY VERCEL_TOKEN

# Every secret .github/workflows/ci.yml reads in the deploy job must now exist.
if [[ "$DRY_RUN" != 1 ]]; then
  stored="$(gh secret list --env "$ENVIRONMENT" --repo "$GITHUB_REPO" --json name --jq '.[].name')"
  missing=()
  for name in "${CI_SECRETS[@]}"; do
    grep -qx "$name" <<<"$stored" || missing+=("$name")
  done
  if (( ${#missing[@]} )); then
    echo "Error: missing in the GitHub environment $ENVIRONMENT: ${missing[*]}" >&2; exit 1
  fi
  echo >&2; echo "Checked: all ${#CI_SECRETS[@]} CI secrets are set in the GitHub environment $ENVIRONMENT." >&2
fi
echo >&2; echo "Done. $ENVIRONMENT is ready for its first pipeline run." >&2
