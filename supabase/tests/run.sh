#!/bin/sh
# Runs both migrations and the access tests in a throwaway local Postgres.
set -e
BIN=$(dirname "$(ls /usr/lib/postgresql/*/bin/initdb | tail -1)")
HERE=$(cd "$(dirname "$0")" && pwd)
DIR=$(mktemp -d)
RUN=""
if [ "$(id -u)" = 0 ]; then chown postgres "$DIR"; RUN="runuser -u postgres --"; fi
$RUN "$BIN/initdb" -D "$DIR/db" -U postgres >/dev/null
$RUN "$BIN/pg_ctl" -D "$DIR/db" -o "-k $DIR -c listen_addresses=''" -l "$DIR/log" -w start >/dev/null
trap '$RUN "$BIN/pg_ctl" -D "$DIR/db" -m immediate stop >/dev/null' EXIT
for f in "$HERE/stub.sql" "$HERE/../001_accounts.sql" "$HERE/../002_community_admin.sql" "$HERE/access_test.sql"; do
  psql -h "$DIR" -U postgres -d postgres -q -t -A -v ON_ERROR_STOP=1 < "$f"
done
