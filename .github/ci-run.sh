#!/usr/bin/env bash
# Runs one CI command so that its outcome is visible without opening the log:
#
#   [LIMIT=seconds] [EXPECT=regex] .github/ci-run.sh <title> <command...>
#
# - LIMIT:  after this time the stacks of all JVMs are printed and the command fails.
# - EXPECT: the output must contain a matching line. The line is reported as a notice.
# - On failure the end of the output becomes an annotation of the run.
set -uo pipefail

title=$1
shift
limit=${LIMIT:-1200}
log=$(mktemp)


annotate() { # level, title, text on stdin
    local text
    text=$(tr -d '\r' | sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')
    echo "::$1 title=$2::$text"
}

stop_jvms() {
    for pid in $(jps -q); do
        if [ "${RUNNER_OS:-}" = Windows ]; then taskkill //F //PID "$pid"; else kill -9 "$pid"; fi
    done >/dev/null 2>&1
}

"$@" >"$log" 2>&1 &
command_pid=$!
tail -f "$log" &
tail_pid=$!

hung=
for ((second = 0; ; second++)); do
    kill -0 "$command_pid" 2>/dev/null || break
    if ((second >= limit)); then
        hung=1
        break
    fi
    sleep 1
done

if [ "$hung" ]; then
    stacks=$(mktemp)
    jps -lm
    # The JVM started last by Gradle is the one that hangs; the Gradle processes themselves are not interesting.
    for pid in $(jps -l | grep -v -i -E 'gradle|jps' | cut -d' ' -f1); do
        echo "=== JVM $pid"
        timeout 60 jcmd "$pid" Thread.print 2>&1
    done >"$stacks"
    cat "$stacks"
    { jps -l; grep -v '^$' "$stacks" | cut -c1-160 | grep -A14 -E '^=== |"(main|Server thread|DestroyJavaVM|SIG|Thread-)|jcmd|Exception'; } | head -c 30000 |
        annotate error "$title: JVM stacks after ${limit}s"
    stop_jvms
    status=124
else
    wait "$command_pid"
    status=$?
fi
sleep 1
kill "$tail_pid" 2>/dev/null

if [ "$status" = 0 ] && [ -n "${EXPECT:-}" ]; then
    if grep -m 5 -E "$EXPECT" "$log" >"$log.found"; then
        annotate notice "$title" <"$log.found"
    else
        echo "Expected output not found: $EXPECT" >>"$log"
        status=1
    fi
fi
if [ "$status" != 0 ]; then
    tail -n 60 "$log" | cut -c1-300 | annotate error "$title failed (exit code $status)"
fi
exit "$status"
