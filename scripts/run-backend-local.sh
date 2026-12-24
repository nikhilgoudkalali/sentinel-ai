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
# `.env` is parsed as data, never executed as shell. Supported syntax:
#   KEY=VALUE            unquoted values may contain spaces and shell
#                        metacharacters; ` #` starts an inline comment
#   KEY="VALUE"          double quotes support \n \r \t \" \\ \$ escapes
#   KEY='VALUE'          single quotes keep the value literal
#   export KEY=VALUE     optional `export ` prefix
# Unquoted and double-quoted values expand `$VAR`, `${VAR}`, `${VAR:-default}`,
# `${VAR-default}`, `${VAR:?message}`, `${VAR?message}`, `${VAR:+alt}`,
# `${VAR+alt}` and `$$` (literal `$`), matching Docker Compose. Single-quoted
# values do not expand. Blank lines and lines starting with `#` are ignored,
# a leading UTF-8 BOM is skipped, and duplicate keys use the last value.
#
# Variables already present in the process environment are never overwritten
# from `.env`, matching `docker compose`: an exported value (even an empty one)
# wins and is also what `$VAR` references inside `.env` resolve to.
#
# Usage: scripts/run-backend-local.sh [extra Maven arguments ...]
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
env_file="$repo_root/.env"
backend_dir="$repo_root/backend"

env_source=""
env_line=0
LOOKED_UP_VALUE=""
LOOKED_UP_IS_SET=""
EXPANDED_VALUE=""
BRACED_RESULT=""
PARSED_VALUE=""
ORIGINAL_ENVIRONMENT_VARIABLES=()

fail_env() {
  echo "error: $env_source:$env_line: $*" >&2
  exit 1
}

trim() {
  local value="$1"
  value="${value#"${value%%[![:space:]]*}"}"
  value="${value%"${value##*[![:space:]]}"}"
  printf '%s' "$value"
}

capture_original_environment() {
  local name
  ORIGINAL_ENVIRONMENT_VARIABLES=()
  while IFS= read -r name; do
    ORIGINAL_ENVIRONMENT_VARIABLES+=("$name")
  done < <(compgen -e)
}

defined_in_original_environment() {
  local candidate="$1"
  local name
  if [[ ${#ORIGINAL_ENVIRONMENT_VARIABLES[@]} -eq 0 ]]; then
    return 1
  fi
  for name in "${ORIGINAL_ENVIRONMENT_VARIABLES[@]}"; do
    if [[ "$name" == "$candidate" ]]; then
      return 0
    fi
  done
  return 1
}

lookup_variable() {
  local name="$1"
  eval "LOOKED_UP_VALUE=\"\${$name-}\""
  eval "LOOKED_UP_IS_SET=\"\${$name+x}\""
}

resolve_braced() {
  local expression="$1"
  local name op word
  local name_pattern='^[A-Za-z_][A-Za-z0-9_]*$'
  local operator_pattern='^([A-Za-z_][A-Za-z0-9_]*)(:-|:\?|:\+|-|\?|\+)(.*)$'

  if [[ "$expression" =~ $name_pattern ]]; then
    lookup_variable "$expression"
    BRACED_RESULT="$LOOKED_UP_VALUE"
    return 0
  fi

  if [[ "$expression" =~ $operator_pattern ]]; then
    name="${BASH_REMATCH[1]}"
    op="${BASH_REMATCH[2]}"
    word="${BASH_REMATCH[3]}"
    lookup_variable "$name"
    case "$op" in
      ':-')
        if [[ -z "$LOOKED_UP_IS_SET" || -z "$LOOKED_UP_VALUE" ]]; then
          expand_value "$word"
          BRACED_RESULT="$EXPANDED_VALUE"
        else
          BRACED_RESULT="$LOOKED_UP_VALUE"
        fi
        ;;
      '-')
        if [[ -z "$LOOKED_UP_IS_SET" ]]; then
          expand_value "$word"
          BRACED_RESULT="$EXPANDED_VALUE"
        else
          BRACED_RESULT="$LOOKED_UP_VALUE"
        fi
        ;;
      ':?')
        if [[ -z "$LOOKED_UP_IS_SET" || -z "$LOOKED_UP_VALUE" ]]; then
          fail_env "required variable \${$name} is missing or empty${word:+: $word}"
        fi
        BRACED_RESULT="$LOOKED_UP_VALUE"
        ;;
      '?')
        if [[ -z "$LOOKED_UP_IS_SET" ]]; then
          fail_env "required variable \${$name} is missing${word:+: $word}"
        fi
        BRACED_RESULT="$LOOKED_UP_VALUE"
        ;;
      ':+')
        if [[ -n "$LOOKED_UP_IS_SET" && -n "$LOOKED_UP_VALUE" ]]; then
          expand_value "$word"
          BRACED_RESULT="$EXPANDED_VALUE"
        else
          BRACED_RESULT=""
        fi
        ;;
      '+')
        if [[ -n "$LOOKED_UP_IS_SET" ]]; then
          expand_value "$word"
          BRACED_RESULT="$EXPANDED_VALUE"
        else
          BRACED_RESULT=""
        fi
        ;;
    esac
    return 0
  fi

  fail_env "unsupported variable expression \${$expression}"
}

expand_value() {
  local rest="$1"
  local output=""
  local dollar='$'
  local close_brace='}'
  local prefix name chunk
  local name_pattern='^([A-Za-z_][A-Za-z0-9_]*)(.*)$'

  while [[ "$rest" == *"$dollar"* ]]; do
    prefix="${rest%%$dollar*}"
    output+="$prefix"
    rest="${rest#*$dollar}"
    case "$rest" in
      '')
        output+="$dollar"
        ;;
      "$dollar"*)
        output+="$dollar"
        rest="${rest#?}"
        ;;
      '{'*)
        rest="${rest#?}"
        if [[ "$rest" != *"$close_brace"* ]]; then
          fail_env "unterminated \${...} expression"
        fi
        chunk="${rest%%$close_brace*}"
        rest="${rest#*$close_brace}"
        resolve_braced "$chunk"
        output+="$BRACED_RESULT"
        ;;
      [A-Za-z_]*)
        if [[ "$rest" =~ $name_pattern ]]; then
          name="${BASH_REMATCH[1]}"
          rest="${BASH_REMATCH[2]}"
          lookup_variable "$name"
          output+="$LOOKED_UP_VALUE"
        fi
        ;;
      *)
        output+="$dollar"
        ;;
    esac
  done

  EXPANDED_VALUE="$output$rest"
}

check_trailing_after_quote() {
  local rest
  rest="$(trim "$1")"
  if [[ -n "$rest" && "$rest" != '#'* ]]; then
    fail_env "unexpected characters after closing quote: $rest"
  fi
}

parse_value() {
  local raw
  raw="$(trim "$1")"

  if [[ -z "$raw" ]]; then
    PARSED_VALUE=""
    return 0
  fi

  case "$raw" in
    \'*)
      local quote="'"
      local content="${raw#?}"
      if [[ "$content" != *"$quote"* ]]; then
        fail_env "unterminated single-quoted value"
      fi
      PARSED_VALUE="${content%%$quote*}"
      check_trailing_after_quote "${content#*$quote}"
      ;;
    '"'*)
      local rest="${raw#?}"
      local body=""
      local closed=0
      local ordinary_pattern='^([^"\\]*)(.*)$'
      local next_pattern='^(.)(.*)$'
      local next
      while :; do
        if [[ "$rest" =~ $ordinary_pattern ]]; then
          body+="${BASH_REMATCH[1]}"
          rest="${BASH_REMATCH[2]}"
        fi
        if [[ -z "$rest" ]]; then
          break
        fi
        case "$rest" in
          '"'*)
            rest="${rest#?}"
            closed=1
            break
            ;;
          \\*)
            rest="${rest#?}"
            if [[ -z "$rest" ]]; then
              break
            fi
            if [[ "$rest" =~ $next_pattern ]]; then
              next="${BASH_REMATCH[1]}"
              rest="${BASH_REMATCH[2]}"
            fi
            case "$next" in
              'n') body+=$'\n' ;;
              'r') body+=$'\r' ;;
              't') body+=$'\t' ;;
              '"') body+='"' ;;
              '\') body+='\' ;;
              '$') body+='$$' ;;
              *) body+="\\$next" ;;
            esac
            ;;
        esac
      done
      if [[ "$closed" -ne 1 ]]; then
        fail_env "unterminated double-quoted value"
      fi
      expand_value "$body"
      PARSED_VALUE="$EXPANDED_VALUE"
      check_trailing_after_quote "$rest"
      ;;
    *)
      local value="${raw%%[[:space:]]#*}"
      value="${value%"${value##*[![:space:]]}"}"
      expand_value "$value"
      PARSED_VALUE="$EXPANDED_VALUE"
      ;;
  esac
}

load_env_file() {
  env_source="$1"
  local line key raw_value trimmed
  local valid_name='^[A-Za-z_][A-Za-z0-9_]*$'

  capture_original_environment

  while IFS= read -r line || [[ -n "$line" ]]; do
    env_line=$((env_line + 1))
    if [[ "$env_line" -eq 1 ]]; then
      line="${line#$'\xEF\xBB\xBF'}"
    fi
    line="${line%$'\r'}"
    trimmed="$(trim "$line")"
    if [[ -z "$trimmed" || "$trimmed" == '#'* ]]; then
      continue
    fi
    if [[ "$trimmed" == export[[:space:]]* ]]; then
      trimmed="$(trim "${trimmed#export}")"
    fi
    if [[ "$trimmed" != *=* ]]; then
      fail_env "expected KEY=VALUE"
    fi
    key="$(trim "${trimmed%%=*}")"
    raw_value="${trimmed#*=}"
    if [[ ! "$key" =~ $valid_name ]]; then
      fail_env "invalid variable name '$key'"
    fi
    parse_value "$raw_value"
    if defined_in_original_environment "$key"; then
      continue
    fi
    export "$key=$PARSED_VALUE"
  done < "$env_source"
}

if [[ ! -x "$backend_dir/mvnw" ]]; then
  echo "error: Maven wrapper not found at $backend_dir/mvnw" >&2
  exit 1
fi

if [[ -f "$env_file" ]]; then
  echo "Loading environment from $env_file"
  load_env_file "$env_file"
else
  echo "No .env found; using the backend's built-in local-profile defaults."
  echo "Copy .env.example to .env to customise database credentials."
fi

# The local profile is the application default. Set it explicitly so the intent
# is obvious and a custom SPRING_PROFILES_ACTIVE from .env is respected.
export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:-local}"

exec "$backend_dir/mvnw" -f "$backend_dir/pom.xml" spring-boot:run "$@"
