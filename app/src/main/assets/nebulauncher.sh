#!/bin/bash
# nebulauncher: the phone's location, calendar, AirPods, battery, sensors and steps as JSON,
# notifications and Android's share sheet, the phone folders the user let
# Linux reach, and the screen, for agents and scripts (see PhoneBridge.kt). Only what the launcher was already allowed; nothing here
# asks for a permission. Drops a request into the launcher's inbox and waits.
# /usr/local/bin/phone, its name until 0.20, runs this too.
set -u
inbox=${NEBULAUNCHER_INBOX:-/run/user/0/phone}

usage() {
  local out=2 code=2
  [ "${1-}" = help ] && out=1 code=0
  cat >&$out <<USAGE
usage: nebulauncher location      {lat, lon, accuracy (metres), time}, approximate
       nebulauncher calendar [days]
                                  the events still to come from today on, 14 days
                                  unless given: [{id, eventId, title, start, end,
                                  allDay, calendar, color, location}]
       nebulauncher airpods       the connected AirPods: batteries, mode, settings
       nebulauncher airpods <control> [value]
                                  off, anc, transparency, adaptive, next;
                                  conversation, oneBud, earDetection [on|off];
                                  adaptiveLevel <0-100>
       nebulauncher battery       {level, charging, status, plugged, saver,
                                  temp, voltage, health, technology, cycles}
       nebulauncher environment    {pressure (hPa), altitude (m, from the
                                  pressure), light (lux), temp (°C), humidity
                                  (%)}, null where the phone has no such sensor
       nebulauncher steps          {today, since}: the steps walked today, counted
                                  from since, in Unix seconds (midnight, or when
                                  the launcher started counting that day)
       nebulauncher notify <title> [text]
                                  a notification on the phone (tapped, it opens
                                  the home screen); prints nothing
       nebulauncher share <file>...
                                  Android's share sheet for the files, for the
                                  user to pick an app; prints nothing
       nebulauncher folders       the phone folders you can reach: [{name}]; the
                                  user adds them in the launcher's settings
                                  (permissions)
       nebulauncher ls [folder[/path]]
                                  what's in one: [{name, dir, size, modified}]
       nebulauncher get <folder/path>... <dest>
                                  copies phone files or folders into Linux, as
                                  cp -r does; prints the paths written
       nebulauncher put <file>... <folder[/path]>
                                  copies Linux files or folders into a phone
                                  folder, as cp -r does, leaving out links inside
                                  a folder; prints the paths written
       nebulauncher pick [dir]    Android's file picker, for the user to choose
                                  files from anywhere on the phone (Download
                                  too); copies them into dir (~/Downloads) and
                                  prints their paths
       nebulauncher screen         what's on the screen now: {app, label, width,
                                  height, keyboard, nodes: [{id, role, text,
                                  desc, label, state, res, bounds: [left, top,
                                  right, bottom], click, edit, scroll, checked,
                                  selected, focused, disabled, range: [min, max,
                                  now]}]}, a line per node; label is what a
                                  field is called, text what's in it; cut: true
                                  when there was more than it lists
       nebulauncher screen shot [file]
                                  a PNG of the screen (in /tmp unless given):
                                  {path, width, height}
       nebulauncher screen open <app|link>
                                  starts an Android or Linux app by its name,
                                  package or id, or opens a link (https:, tel:, geo:, mailto:...)
       nebulauncher screen tap <id> | <x> <y> | <text> | text <text>
                                  taps a node of the last \`nebulauncher screen\`,
                                  a point in pixels, or the node with that text;
                                  a number alone is an id, so a button that says
                                  7 is: tap text 7
       nebulauncher screen hold <id> | <x> <y> | <text> | text <text>
                                  the same, held down (a long press)
       nebulauncher screen scroll up|down|left|right [id]
                                  scrolls the list a node is in, or the
                                  screen's biggest (down shows what's below)
       nebulauncher screen scroll to <text>
                                  until a node says it, down to the list's end
                                  and then up: prints that node
       nebulauncher screen swipe <x1> <y1> <x2> <y2> [ms]
                                  a finger from one point to the other
                                  (300 ms unless given)
       nebulauncher screen zoom in|out [<x> <y>]
                                  two fingers around a point, or the middle of
                                  the screen
       nebulauncher screen set <id> | <text> <value>
                                  moves a slider (a node with a range)
       nebulauncher screen type [<id> | <label>] <text>
                                  types at the cursor of the field with the
                                  focus, or the one named, like the keyboard
       nebulauncher screen fill [<id> | <label>] <text>
                                  replaces that field's whole text
       nebulauncher screen key <key>
                                  enter, tab, backspace, delete, escape, space,
                                  up, down, left, right, home, end, pageup,
                                  pagedown, selectall, copy, cut or paste in
                                  that field (enter needs Android 11, the
                                  others 13)
       nebulauncher screen wait <text> [seconds]
                                  until a node with that text shows (10 s
                                  unless given): prints that node
       nebulauncher screen back | home | recents
                                  Android's back, home and recent apps
       nebulauncher screen notifications | quick
                                  pulls down the notifications or the quick
                                  settings; back closes them
                                  acting in an app (tap, hold, scroll, swipe,
                                  zoom, set, type, fill, key) asks the user once for each
                                  app; all of screen needs the launcher from
                                  GitHub or F-Droid, with "screen lock and
                                  agents" on in its settings (permissions).
                                  Each prints nothing once the screen has
                                  settled
       nebulauncher version       {version, versionCode, commands}

Words that start with - are kept for options; put -- before one meant as
a title, text or file (nebulauncher notify -- "-5 degrees out").
/sdcard holds only files Linux put there itself (any in Download and
Documents); the rest of the phone's files are reached through the folders.
Times are Unix seconds. Prints JSON and exits 0, or says why not on stderr:
  1  nothing to say (no fix yet, no AirPods connected, no such file...)
  2  wrong arguments
  3  the launcher isn't allowed it: a widget showing it asks, or Android's
     settings for the app (notifications: the launcher's settings, permissions;
     a phone folder: the launcher's settings, permissions); or the user said no
  4  the launcher isn't running or didn't answer
USAGE
  exit $code
}

absolute() {
  case $1 in
    /*) printf '%s' "$1" ;;
    *) printf '%s' "$PWD/$1" ;;
  esac
}

[ $# -ge 1 ] || usage
case $1 in
  -h | --help | help) usage help ;;
  --version) set -- version ;;
esac
cmd=$1
shift
words=()
while [ $# -gt 0 ]; do
  case $1 in
    --)
      shift
      words+=("$@")
      break
      ;;
    -h | --help) usage help ;;
    -?*)
      echo "nebulauncher: $cmd has no option $1 (put -- before a word that starts with -)" >&2
      exit 2
      ;;
    *) words+=("$1") ;;
  esac
  shift
done
set -- "$cmd" ${words[@]+"${words[@]}"}
case $1 in
  location | battery | environment | steps | version | folders) [ $# -eq 1 ] || usage ;;
  ls) [ $# -le 2 ] || usage ;;
  calendar) [ $# -le 2 ] || usage ;;
  airpods) [ $# -le 3 ] || usage ;;
  notify) [ $# -ge 2 ] && [ $# -le 3 ] && [ -n "$2" ] || usage ;;
  share)
    [ $# -ge 2 ] || usage
    args=(share)
    for f in "${@:2}"; do
      if [ ! -f "$f" ]; then
        echo "nebulauncher: share: $f isn't a file" >&2
        exit 2
      fi
      args+=("$(absolute "$f")")
    done
    set -- "${args[@]}"
    ;;
  get)
    [ $# -ge 3 ] || usage
    set -- "${@:1:$#-1}" "$(absolute "${!#}")"
    ;;
  put)
    [ $# -ge 3 ] || usage
    args=(put)
    for f in "${@:2:$#-2}"; do
      if [ ! -e "$f" ]; then
        echo "nebulauncher: put: no $f" >&2
        exit 2
      fi
      args+=("$(absolute "$f")")
    done
    set -- "${args[@]}" "${!#}"
    ;;
  pick)
    [ $# -le 2 ] || usage
    [ $# -eq 1 ] || set -- pick "$(absolute "$2")"
    ;;
  screen)
    [ "${2-}" != shot ] || [ $# -ne 3 ] || set -- screen shot "$(absolute "$3")"
    ;;
  *) usage ;;
esac
if [ ! -d "$inbox" ]; then
  echo "nebulauncher: the launcher isn't listening; is it running?" >&2
  exit 4
fi

fast=
enable -f /usr/lib/bash/sleep sleep 2>/dev/null && fast=1
enable -f /usr/lib/bash/rm rm 2>/dev/null

id="${EPOCHREALTIME/./}-$$"
printf '%s\0' "$@" >"$inbox/$id.req"

acked=
ms=0
while :; do
  if [ -f "$inbox/$id.done" ]; then
    reply=
    IFS= read -r -d '' reply <"$inbox/$id.done"
    reply=${reply%$'\n'}
    rm -f "$inbox/$id.done" "$inbox/$id.ack"
    case ${reply%%$'\n'*} in
      ok)
        [ "$reply" = ok ] || printf '%s\n' "${reply#*$'\n'}"
        exit 0
        ;;
      usage:*) code=2 ;;
      denied:*) code=3 ;;
      *) code=1 ;;
    esac
    echo "nebulauncher: ${reply#*: }" >&2
    exit $code
  fi
  [ -n "$acked" ] || [ ! -f "$inbox/$id.ack" ] || acked=$ms
  if [ -z "$acked" ] && ((ms >= 5000)); then
    rm -f "$inbox/$id.req"
    echo "nebulauncher: the launcher didn't take the request; is it running?" >&2
    exit 4
  fi
  if [ -n "$acked" ] && ((ms - acked >= 120000)); then
    rm -f "$inbox/$id.ack"
    echo "nebulauncher: the launcher took the request but didn't answer in 2 minutes" >&2
    exit 4
  fi
  if [ -n "$fast" ] && ((ms < 500)); then
    sleep 0.01
    ((ms += 10))
  else
    sleep 0.1
    ((ms += 100))
  fi
done
