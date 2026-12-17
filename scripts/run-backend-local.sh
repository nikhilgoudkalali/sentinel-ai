#!/usr/bin/env bash
#
# Run the Sentinel AI backend against the local Docker Compose database.
#
# Spring Boot does not read `.env` files itself. This helper exports the
# variables from the repository-root `.env` (created from `.env.example`) so
# that `spring-boot:run` talks to the same PostgreSQL instance as
# `docker compose`. Without a `.env`, the backend falls back to the defaults in
# `backend/src/main/resources/application.yml`, which match `.env.example`.
#
# Usage: scripts/run-backend-local.sh [extra Maven arguments ...]
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
env_file="$repo_root/.env"
backend_dir="$repo_root/backend"

if [[ ! -x "$backend_dir/mvnw" ]]; then
  echo "error: Maven wrapper not found at $backend_dir/mvnw" >&2
  exit 1
fi

if [[ -f "$env_file" ]]; then
  echo "Loading environment from $env_file"
  set -a
  # shellcheck disable=SC1090
  . "$env_file"
  set +a
else
  echo "No .env found; using the backend's built-in local-profile defaults."
  echo "Copy .env.example to .env to customise database credentials."
fi

# The local profile is the application default. Set it explicitly so the intent
# is obvious and a custom SPRING_PROFILES_ACTIVE from .env is respected.
export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:-local}"

exec "$backend_dir/mvnw" -f "$backend_dir/pom.xml" spring-boot:run "$@"
