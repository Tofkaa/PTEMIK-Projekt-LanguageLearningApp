#!/bin/sh
set -eu
: "${POSTGRES_APP_USER:?Set POSTGRES_APP_USER}"
: "${POSTGRES_APP_PASSWORD:?Set POSTGRES_APP_PASSWORD}"
: "${PGPASSWORD:?Set the bootstrap administrator password}"
: "${POSTGRES_APP_CONNECTION_LIMIT:=16}"
export POSTGRES_APP_CONNECTION_LIMIT
case "$POSTGRES_APP_USER" in ''|pg_*|*[!a-z0-9_]*|[0-9]*) echo 'Invalid runtime role name' >&2; exit 2;; esac
[ "${#POSTGRES_APP_USER}" -le 63 ] || exit 2
[ "${#POSTGRES_APP_PASSWORD}" -ge 32 ] || { echo 'Runtime password must contain at least 32 characters' >&2; exit 2; }
[ "$POSTGRES_APP_PASSWORD" != "$PGPASSWORD" ] || { echo 'Use an independent runtime password' >&2; exit 2; }
case "$POSTGRES_APP_CONNECTION_LIMIT" in ''|*[!0-9]*) exit 2;; esac
[ "$POSTGRES_APP_CONNECTION_LIMIT" -ge 4 ] && [ "$POSTGRES_APP_CONNECTION_LIMIT" -le 32 ] || exit 2
# Credentials stay in the environment/psql variables, never command arguments or generated logs.
split=false
if [ "${RELEASE_SPLIT_ROLES:-false}" = true ]; then
    : "${MIGRATION_DB_USER:?Missing migration role}" "${MIGRATION_DB_PASSWORD:?Missing migration password}"
    case "$MIGRATION_DB_USER" in pg_*|*[!a-z0-9_]*|[0-9]*) exit 2;; esac
    [ "${#MIGRATION_DB_USER}" -le 63 ] && [ "${#MIGRATION_DB_PASSWORD}" -ge 32 ] || exit 2
    [ "$MIGRATION_DB_USER" != "$POSTGRES_APP_USER" ] && [ "$MIGRATION_DB_USER" != "$PGUSER" ] || exit 2
    [ "$MIGRATION_DB_PASSWORD" != "$PGPASSWORD" ] && [ "$MIGRATION_DB_PASSWORD" != "$POSTGRES_APP_PASSWORD" ] || exit 2
    split=true
fi
psql -X -q -v ON_ERROR_STOP=1 -v split="$split" -f /usr/local/share/languageapp/bootstrap-app-role.sql >/dev/null
echo 'Application database role ready'
