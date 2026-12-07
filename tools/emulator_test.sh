#!/usr/bin/env bash
# Emulator UI test for Hurricane Atlas XR, driven through pico-cli semantic actions.
# Usage: tools/emulator_test.sh <evidence-dir>
# Requires a running PICO Emulator and the debug APK installed.
set -u
E=${1:-evidence}; mkdir -p "$E"
P=io.oarcle.hurricaneatlas
LOG="$E/emulator-test.log"; : > "$LOG"
say(){ echo "$(date -u +%H:%M:%S) $*" | tee -a "$LOG"; }
act(){ local r; r=$(pico-cli interact act --package $P --text "$1" --action click --format json 2>/dev/null \
  | python3 -c "import json,sys;print(json.load(sys.stdin).get('tool_status'))" 2>/dev/null); say "click '$1' -> ${r:-ERROR}"; sleep "${2:-3}"; }
# Click by node ID: needed for short labels such as the "5" chip, which --text does not resolve.
node_of(){ pico-cli interact query --package $P --format json 2>/dev/null | python3 -c "
import json,sys;d=json.load(sys.stdin)['data']
print(next((c['node'] for c in d.get('controls',[]) if c.get('name')==sys.argv[1] and c.get('role')=='Button'),''))" "$1"; }
actn(){ local n r; n=$(node_of "$1"); r=$(pico-cli interact act --package $P --node "$n" --action-id 16 --action click --format json 2>/dev/null \
  | python3 -c "import json,sys;print(json.load(sys.stdin).get('tool_status'))" 2>/dev/null); say "click node '$1' ($n) -> ${r:-ERROR}"; sleep "${2:-3}"; }
checked(){ pico-cli interact query --package $P --format json 2>/dev/null | python3 -c "
import json,sys;d=json.load(sys.stdin)['data']
print(','.join(c['name'] for c in d.get('controls',[]) if 'checked' in c.get('state',[])))"; }
names(){ pico-cli interact query --package $P --format json 2>/dev/null | python3 -c "
import json,sys;d=json.load(sys.stdin)['data']
print('\n'.join(c.get('name','') for c in d.get('controls',[])))
print('\n'.join((c.get('name') or c.get('text','')) if isinstance(c,dict) else str(c) for c in d.get('content',[])))"; }
first_storm(){ names | grep -E '^[0-9]{4} · ' | sed -n "${1:-1}p"; }
alive(){ adb shell pidof $P >/dev/null && say "process alive (pid $(adb shell pidof $P))" || { say "PROCESS DEAD"; exit 1; }; }

adb logcat -c
adb shell am force-stop $P; pico-cli app launch $P >/dev/null 2>&1
for i in $(seq 1 30); do adb logcat -d | grep -q "scene ready" && break; sleep 2; done
adb logcat -d | grep -E "I HurricaneAtlas" | tee -a "$LOG"
alive

say "--- selection sequence (list route) ---"
for n in 1 2 3; do
  s=$(first_storm $n); [ -z "$s" ] && break
  act "$s"; names | grep -E "Peak wind|Min. pressure" | tee -a "$LOG"
  act "Back to list"
done
say "--- filters ---"
act "1990s"; act "3+"; act "Antigua"; s=$(first_storm 1); say "first in list: $s"; act "$s"
act "2020s" ; say "(filter change while a storm is selected clears the selection)"
actn "5"; say "checked chips: $(checked)"; s=$(first_storm 1); say "first cat-5 in list: $s"
act "All"; act "1+"; act "Guadeloupe"
alive
say "--- 60 s stability ---"
sleep 60
alive
if adb logcat -d | grep -q "FATAL EXCEPTION"; then say "FATAL found in logcat"; adb logcat -d | grep -A5 "FATAL" >> "$LOG"; exit 1; fi
say "no FATAL in logcat"
