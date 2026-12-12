#!/usr/bin/env bash
set -e
JAR="${JAR:-engine-server/target/engine-server-0.0.1-SNAPSHOT.jar}"
JAVA_OPTS="${JAVA_OPTS:--Xmx256m}"
echo "Starting worker role"
exec java $JAVA_OPTS -Dspring.profiles.active=worker -jar "$JAR"
