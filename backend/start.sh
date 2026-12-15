#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -d /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home ]]; then
    export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
elif [[ -x /usr/libexec/java_home ]]; then
    export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
fi
if [[ ! -e .env ]]; then bash backend/init-local-env.sh; fi
mvn -B -ntp -f backend/pom.xml -DskipTests package
docker compose --env-file .env -f backend/docker-compose.yml up -d --build --wait
printf 'Веб-интерфейс: http://localhost:%s/\n' "$(sed -n 's/^KR3_WEB_PORT=//p' .env | awk 'NR==1{print; found=1} END{if (!found) print 18083}')"
