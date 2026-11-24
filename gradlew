#!/usr/bin/env sh
DEFAULT_JVM_OPTS=""
GRADLE_OPTS="$GRADLE_OPTS $DEFAULT_JVM_OPTS"

APP_NAME="Gradle"
APP_BASE_NAME=`basename "$0"`

MAX_WARN=4

warn () {
    echo "$*"
} >&2

die () {
    echo
    echo "$*"
    echo
    exit 1
} >&2

app_home=$(pwd -P)
CLASSPATH=$app_home/gradle/wrapper/gradle-wrapper.jar

exec java $DEFAULT_JVM_OPTS $GRADLE_OPTS -classpath "$CLASSPATH" org.gradle.wrapper.GradleWrapperMain "$@"
