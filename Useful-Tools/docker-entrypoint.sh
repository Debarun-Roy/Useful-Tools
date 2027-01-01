#!/bin/sh
set -eu

if [ -n "${RAILWAY_ENVIRONMENT_ID:-}" ] && [ "${UT_PROFILE:-}" = staging ]; then
    if [ "${RAILWAY_VOLUME_MOUNT_PATH:-}" != /databases ]; then
        echo "Staging requires its Railway volume mounted at /databases" >&2
        exit 1
    fi
    case "${SQLITE_DB_PATH:-}" in
        /databases/*) ;;
        *)
            echo "Staging SQLITE_DB_PATH must be inside /databases" >&2
            exit 1
            ;;
    esac
fi

if [ ! -s "${SQLITE_DB_PATH:-}" ] && [ "${UT_PROFILE:-}" != staging ]; then
    echo "A non-empty application database is required outside staging" >&2
    exit 1
fi

exec catalina.sh run
