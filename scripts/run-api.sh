#!/usr/bin/env bash
set -e
JAR="${JAR:-engine-server/target/engine-server-0.0.1-SNAPSHOT.jar}"
JAVA_OPTS="${JAVA_OPTS:--Xmx256m}"
echo "Starting API role"
exec java $JAVA_OPTS -Dspring.profiles.active=api -jar "$JAR"
