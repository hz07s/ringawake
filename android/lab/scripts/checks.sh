# The checks of the laboratory in the emulator: bash android/lab/scripts/checks.sh <check>...
# Each one prints what the phone was doing, not only what the app says. See emulator.sh to start it.
# If the emulator stops answering or its clock stops, everything ends there with a line that starts with STOP and exit code 1.
. "$(dirname "${BASH_SOURCE[0]}")/emulator.sh"

fail() { echo "STOP: $1" >&2; exit 1; }
guard() { alive || exit 1; }
# A long wait that notices if the emulator freezes or the PC goes to sleep meanwhile.
nap() {
  local end=$((SECONDS + $1)) from left
  while left=$((end - SECONDS)); [ $left -gt 0 ]; do
    from=$SECONDS; sleep $((left < 30 ? left : 30))
    [ $((SECONDS - from)) -lt 60 ] || fail "the PC was asleep for $((SECONDS - from)) s: this check proves nothing"
    guard
  done
}

setvol() { sh_ cmd audio set-volume 4 "$1" >/dev/null; sleep 1; }
calm() { lab awake; lab unmute; sleep 3; }
# Rings with the app closed and the screen off, looks at it twice and turns it off.
ring_closed() {
  killapp >/dev/null; screen_off; lab in --ei seconds 12; sleep 2; sh_ am kill $P
  echo "== $1: [$(sh_ pidof $P)] $(volume)"; sleep 16; state; last; calm; echo "   after: $(volume) sounding:[$(players)]"
}

check_silent() { sh_ cmd audio set-ringer-mode SILENT >/dev/null; setvol 1; ring_closed "ringer silent, alarm volume at the minimum"; }
check_dnd() {
  sh_ cmd notification set_dnd alarms; ring_closed "do not disturb: alarms only"
  sh_ cmd notification set_dnd priority; ring_closed "do not disturb: priority"
  sh_ cmd notification set_dnd none; ring_closed "do not disturb: total silence"
  sh_ cmd notification set_dnd off
}
# Before: Settings > Modes > Do Not Disturb > Alarms & other interruptions > turn off Alarms.
check_dnd_blocked() { sh_ cmd notification set_dnd priority; ring_closed "do not disturb: priority with the alarms blocked"; lab report; sh_ cmd notification set_dnd off; }
check_killed() {
  lab in --ei seconds 5; sleep 12; echo "== killed while it rings"; state; lab kill; sleep 1
  echo "   dead: [$(sh_ pidof $P)] $(volume) sounding:[$(players)]"
  local i back=; for i in $(seq 1 25); do [ -n "$(players)" ] && { back=1; break; }; sleep 1; done
  guard; [ -n "$back" ] && echo "   back after about $i s" || echo "   NOT BACK after 25 s"; sleep 2; state; last; calm; echo "   after: $(volume)"
}
check_rounds() {
  echo "== 3 rounds of 10 s with 5 of pause, nobody touches it"; lab in --ei seconds 4 --ez short true
  local i; for i in $(seq 1 14); do echo "   $(now) sounding:[$(players)]"; sleep 3; done; last
}
check_awake() {
  echo "== turning it off with the button of the screen, and the question"; screen_off; lab in --ei seconds 4 --ez short true; sleep 9
  ui; tapt "Apagar"; sleep 1; echo "   $(now) after «Apagar» sounding:[$(players)]"; ui
  sleep 9; echo "   $(now) question:"; ui | head -3; shot ask
  sleep 9; echo "   $(now) without answer sounding:[$(players)]"; tapt "Ya estoy despierto"; sleep 1; echo "   after «Ya estoy despierto» sounding:[$(players)]"
  sleep 25; echo "   $(now) 25 s later sounding:[$(players)]"; last
}
check_mute() {
  echo "== silenced until tomorrow"; screen_off; lab in --ei seconds 4 --ez short true; sleep 9; shot ring; tapt "Silenciar"; sleep 1; echo "   sounding:[$(players)]"
  sleep 25; echo "   25 s later sounding:[$(players)]"; last; lab now; sleep 5; echo "   that friend insists: sounding:[$(players)]"; last; calm
}
check_volume_key() {
  echo "== volume button"; screen_off; lab in --ei seconds 4 --ez short true; sleep 8; sh_ input keyevent 25; sleep 1; echo "   sounding:[$(players)]"; sleep 7; echo "   next round sounding:[$(players)]"; calm
}
check_now() {
  echo "== the same message twice"; killapp; screen_off; lab now --es id once; sleep 7; state; last; calm; lab now --es id once; sleep 5; echo "   repeated: sounding:[$(players)]"
}
# The alarm has to be more than an hour away, or Android refuses deep idle. The clock is moved so as not to wait for it.
check_far_idle() {
  echo "== deep idle"; calm; lab in --ei seconds 4200; sleep 3; killapp; idle; state
  sh_ cmd alarm set-time $((($(sh_ date +%s) + 4020) * 1000)); sleep 3; sh_ am kill $P; state
  nap 180; state; last; sh_ dumpsys deviceidle | sed -n '/Idling history/,/Whitelist/p' | head -12; calm; unidle
}
check_revoke() {
  echo "== revoked while it rings, and while it waits to ask"; lab in --ei seconds 4 --ez short true; sleep 8; echo "   sounding:[$(players)]"; lab revoke; sleep 2
  echo "   revoked: sounding:[$(players)]"; last; lab unmute; lab in --ei seconds 4 --ez short true; sleep 8; lab stop; sleep 2; lab revoke; sleep 25
  echo "   no question: sounding:[$(players)]"; last; calm
}
check_night() {
  local n=${1:-8} minutes=${2:-12}
  echo "== night of $n alarms in $minutes minutes"; lab night --ei seconds $((minutes * 60)) --ei count "$n" ${3:-}; sleep 3; killapp; idle
  nap $((minutes * 60 + 90)); report; unidle
}
check_reboot() {
  echo "== reboot with PIN, without unlocking"; sh_ locksettings set-pin 1234; lab in --ei seconds "${1:-150}"; sleep 4; echo "   $(now) $(slots)"
  adb reboot; sleep 25; booted || fail "it did not start again after the reboot"; guard; echo "   $(now) user: $(sh_ dumpsys user | grep -m1 -oE 'RUNNING_\w+')"; slots
  local i; for i in $(seq 1 60); do [ -n "$(players)" ] && break; [ $((i % 10)) = 0 ] && guard; sleep 3; done
  [ -n "$(players)" ] || echo "   NOT RINGING"
  sleep 3; echo "   $(now) user: $(sh_ dumpsys user | grep -m1 -oE 'RUNNING_\w+')"; state; shot reboot; ui; last
}

for name in "$@"; do declare -F "check_$name" >/dev/null || fail "there is no check called $name"; done
for name in "$@"; do guard; "check_$name"; done
[ $# = 0 ] || guard
