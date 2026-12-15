#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -e .env ]]; then
    printf 'Файл .env уже есть. Дополните его параметрами КР №3 из .env.example.\n'
    exit 1
fi
umask 077
set -o noclobber
{
    printf 'BLOG_POSTGRES_PASSWORD=%s\n' "$(openssl rand -hex 24)"
    printf 'KR3_DB_PASSWORD=%s\n' "$(openssl rand -hex 24)"
    printf 'KR3_JWT_SECRET_BASE64=%s\n' "$(openssl rand -base64 32)"
    printf 'KR3_ADMIN_EMAIL=admin@example.org\n'
    printf 'KR3_ADMIN_PASSWORD=Blog1!%s\n' "$(openssl rand -hex 16)"
} > .env
printf 'Локальный .env создан. Временный пароль администратора находится в KR3_ADMIN_PASSWORD.\n'
