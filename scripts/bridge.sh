#!/usr/bin/env bash
# Talks to the debug-only dev bridge running inside Lunaris on a device.
# Reads lunaris.bridge.{host,port,token} from local.properties.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"

prop() { sed -n "s/^$1=//p" "$root/local.properties" | tr -d '\r'; }

host="$(prop lunaris.bridge.host)"
port="$(prop lunaris.bridge.port)"
token="$(prop lunaris.bridge.token)"
[[ -n "$host" && -n "$token" ]] || { echo "lunaris.bridge.host/token missing in local.properties" >&2; exit 1; }
base="http://$host:${port:-7272}"

urlencode() {
    local LC_ALL=C s="$1" out="" c i
    for ((i = 0; i < ${#s}; i++)); do
        c="${s:i:1}"
        case "$c" in
            [a-zA-Z0-9.~_/-]) out+="$c" ;;
            *) printf -v c '%%%02X' "'$c"; out+="$c" ;;
        esac
    done
    printf '%s' "$out"
}

call() { curl -sS --fail-with-body -H "Authorization: Bearer $token" "$@"; }

usage() {
    cat >&2 <<EOF
usage: $(basename "$0") <command>
  ping
  exec <shell command> [--timeout=<sec>]
  logcat [logcat args]
  pull <remote path> [local path]
  push <local path> <remote path>
  ls [remote dir]
  screenshot [local png]
  icon [local png] [size]
  install [apk]
  click <x> <y>                     left click at display pixels
  start <activity class, e.g. .display.DisplayActivity> [key=value extras...]
  ime <preedit|commit> <UTF-8 text file>
  wine <program> [args...]
  probe
EOF
    exit 2
}

cmd="${1:-}"; shift || true
case "$cmd" in
    ping) call "$base/ping" ;;
    exec)
        timeout=120
        if [[ "${*: -1}" == --timeout=* ]]; then timeout="${*: -1}"; timeout="${timeout#--timeout=}"; set -- "${@:1:$#-1}"; fi
        call -N --data-binary "$*" "$base/exec?timeout=$timeout" ;;
    logcat) call -N --data-binary "logcat -d ${*:--v time}" "$base/exec" ;;
    pull) [[ $# -ge 1 ]] || usage; call -o "${2:-$(basename "$1")}" "$base/file?path=$(urlencode "$1")" ;;
    push) [[ $# -eq 2 ]] || usage; call -T "$1" "$base/file?path=$(urlencode "$2")" ;;
    ls) call "$base/file?path=$(urlencode "${1:-.}")" ;;
    screenshot) call -o "${1:-screenshot.png}" "$base/screenshot" && echo "${1:-screenshot.png}" ;;
    icon) call -o "${1:-icon.png}" "$base/icon?size=${2:-192}" && echo "${1:-icon.png}" ;;
    start) [[ $# -ge 1 ]] || usage; printf '%s\n' "$@" | call --data-binary @- "$base/start" ;;
    ime) [[ $# -eq 2 ]] || usage; call --data-binary "@$2" "$base/ime?mode=$1" ;;
    probe) call "$base/probe" ;;
    click) [[ $# -eq 2 ]] || usage; call -X POST "$base/click?x=$1&y=$2" ;;
    wine) [[ $# -ge 1 ]] || usage; printf '%s\n' "$@" | call --data-binary @- "$base/wine" ;;
    install) call -T "${1:-$root/app/build/outputs/apk/debug/app-debug.apk}" "$base/install" ;;
    *) usage ;;
esac
