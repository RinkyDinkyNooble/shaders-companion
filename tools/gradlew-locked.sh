#!/usr/bin/env bash
# Runs ./gradlew of the checkout in the current folder while holding one lock that every worktree of the repository
# shares, so that builds started side by side wait for each other instead of running out of memory together.
#
#   tools/gradlew-locked.sh -Pmc=1.20.1 build
#   cd .worktrees/some-branch && tools/gradlew-locked.sh :mc26_3:fabric:compileJava
#
# JDK21 (or JAVA_HOME) names the JDK that Gradle itself runs on, 21 or newer; JDK17, JDK21 and JDK25 the ones the
# versions compile with (gradle.properties). In a worktree the bundled shader pack is looked for where the main checkout
# looks for it (bundled_pack_dir).
#
# The lock is the folder gradle.lock in the repository's .git, made atomically with mkdir; "owner" in it says who holds
# it (GRADLE_LOCK_OWNER, or user@host), "start" since when. A held lock is waited for, with a line every minute;
# GRADLE_LOCK_WAIT=<minutes> gives up after that long (0: at once) with exit code 75. One older than 90 minutes is stale
# and taken over. The lock is given back when this script ends, whatever the build's result, also on Ctrl+C or a kill
# (not on kill -9: then it goes stale).
set -u

STALE_SECONDS=$((90 * 60))
POLL_SECONDS=15

fail() {
    echo "gradlew-locked: $*" >&2
    exit 2
}

[ -f ./gradlew ] || fail "no ./gradlew in $(pwd); run it from the checkout's folder"
GIT_DIR_SHARED=$(cd "$(git rev-parse --git-common-dir)" && pwd) || fail "$(pwd) is no git checkout"
MAIN=$(dirname "$GIT_DIR_SHARED")
LOCK="$GIT_DIR_SHARED/gradle.lock"

if [ -n "${JDK21:-}" ]; then
    export JAVA_HOME="$JDK21"
fi
if [ ! -x "${JAVA_HOME:-}/bin/java" ] && [ ! -x "${JAVA_HOME:-}/bin/java.exe" ]; then
    fail "set JDK21 to the folder of a JDK 21: there is no bin/java in '${JAVA_HOME:-}' (JDK21, else JAVA_HOME)"
fi

TOKEN="$$-$RANDOM-$(date +%s)"
HELD=0

lock_start() {
    local start
    start=$(cat "$LOCK/start" 2>/dev/null)
    case "$start" in
        ''|*[!0-9]*) stat -c %Y "$LOCK" 2>/dev/null || date +%s ;;
        *) echo "$start" ;;
    esac
}

release() {
    if [ "$HELD" = 1 ] && grep -q "token $TOKEN" "$LOCK/owner" 2>/dev/null; then
        rm -rf "$LOCK"
    fi
    HELD=0
}
trap release EXIT
trap 'exit 130' INT
trap 'exit 143' TERM HUP

waited=0
last_note=-60
while true; do
    if mkdir "$LOCK" 2>/dev/null; then
        HELD=1
        printf '%s pid %s token %s in %s: gradlew %s\n' "${GRADLE_LOCK_OWNER:-$(whoami)@$(hostname)}" "$$" "$TOKEN" "$(pwd)" "$*" > "$LOCK/owner"
        date +%s > "$LOCK/start"
        break
    fi
    start=$(lock_start)
    age=$(($(date +%s) - start))
    if [ "$age" -ge "$STALE_SECONDS" ]; then
        # Read again just before removing: a lock taken over by someone else in between is not stale
        if [ "$(lock_start)" = "$start" ]; then
            echo "gradlew-locked: taking over a stale lock ($((age / 60)) min old): $(cat "$LOCK/owner" 2>/dev/null)" >&2
            rm -rf "$LOCK"
        fi
        continue
    fi
    if [ -n "${GRADLE_LOCK_WAIT:-}" ] && [ "$waited" -ge $((GRADLE_LOCK_WAIT * 60)) ]; then
        echo "gradlew-locked: gave up after $((waited / 60)) min; the lock is held ($((age / 60)) min) by: $(cat "$LOCK/owner" 2>/dev/null)" >&2
        exit 75
    fi
    if [ $((waited - last_note)) -ge 60 ]; then
        echo "gradlew-locked: waiting for the build lock, held $((age / 60)) min by: $(cat "$LOCK/owner" 2>/dev/null)" >&2
        last_note=$waited
    fi
    sleep "$POLL_SECONDS"
    waited=$((waited + POLL_SECONDS))
done

# The pack's folder is named relative to the main checkout, which a worktree isn't in
EXTRA=()
if [ "$(pwd -P)" != "$(cd "$MAIN" && pwd -P)" ]; then
    case " $* " in
        *" -Pbundled_pack_dir="*) ;;
        *)
            PACK=$(sed -n 's/^bundled_pack_dir=//p' gradle.properties | tr -d '\r')
            case "$PACK" in
                /*|[A-Za-z]:*) ;;
                *) EXTRA+=("-Pbundled_pack_dir=$(cygpath -m "$MAIN" 2>/dev/null || echo "$MAIN")/$PACK") ;;
            esac
            ;;
    esac
fi

began=$(date +%s)
# In the background, so a signal to this script reaches its trap at once (a foreground command delays it), which stops
# the build and gives the lock back
sh ./gradlew ${EXTRA[@]+"${EXTRA[@]}"} "$@" &
child=$!
trap 'kill -INT "$child" 2>/dev/null; wait "$child" 2>/dev/null; exit 130' INT
trap 'kill "$child" 2>/dev/null; wait "$child" 2>/dev/null; exit 143' TERM HUP
wait "$child"
status=$?
echo "gradlew-locked: gradlew $* exited $status after $(($(date +%s) - began)) s" >&2
exit $status
