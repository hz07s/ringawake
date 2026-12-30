# The checks of phase 1 in the emulator, with the `trial` version of the laboratory: bash android/lab/scripts/sync.sh <check>...
# First: ./gradlew :lab:assembleTrial, `node android/lab/scripts/friend.ts` in another terminal, and an emulator started with emulator.sh.
. "$(dirname "${BASH_SOURCE[0]}")/emulator.sh"
TRIAL="$R/lab/build/outputs/apk/trial/lab-trial.apk"

fail() { echo "STOP: $1" >&2; exit 1; }
# Something of the app with an answer. The words with spaces go quoted twice: they cross two shells.
ask() { local a=$1; shift; adb shell am broadcast --receiver-foreground -n $P/.TrialReceiver -a "$a" "$@" | tr -d '\r' | sed -n 's/.*data="\(.*\)".*/\1/p'; }
friend() { curl -s "localhost:8899/$1"; }
sounds() { [ -n "$(players)" ] && echo "SOUNDING $(players)" || echo quiet; }
# until_ <seconds> <text> <command...>: waits until its answer has that text.
until_() { local end=$((SECONDS + $1)) want=$2 got; shift 2; while :; do got=$("$@"); case "$got" in *$want*) echo "$got"; return 0;; esac; [ $SECONDS -lt $end ] || { echo "NOT \"$want\": $got"; return 1; }; sleep 1; done; }
locked() { sh_ dumpsys window | grep -qE 'mDreamingLockscreen=true|isKeyguardShowing=true|mShowingLockscreen=true'; }
open_app() { sh_ input keyevent 224; if locked; then screen_off; sleep 1; unlock; fi; sh_ wm dismiss-keyguard; sh_ am start -W -n $P/.MainActivity >/dev/null; sleep 1; }
quiet() { lab awake; until_ 10 quiet sounds >/dev/null; }

# The version of the owner first, with something inside.
check_update() {
  local old=$1
  adb uninstall $P >/dev/null; T=180 adb install -g "$(cygpath -w "$old")" >/dev/null || fail "the old one does not install"
  open_app; lab in --ei seconds 170; lab now --es id before; sleep 6; echo "== before: $(sounds)"; lab awake; sleep 2; lab in --ei seconds 3000; sleep 1; report | sed -n '1,40p'
  T=180 adb install -r -g "$(cygpath -w "$TRIAL")" | tail -1; sleep 3
  echo "== after: $(ask rows)"; slots
  until_ 200 SOUNDING sounds; state; quiet; echo "   $(ask rows)"
}
check_snooze() {
  echo "== own alarm, snoozed for 20 s"; ask own --ei in 5 --ei snooze 20 --es name Trabajo; screen_off; echo "   $(until_ 75 SOUNDING sounds) $(now)"; sleep 2; ui; shot own
  tapt "Posponer" || tapt "10 min"; sleep 1; echo "   $(now) after the button: $(sounds)"; ui | head -5
  echo "   $(now) $(until_ 40 SOUNDING sounds) $(now)"; tapt "Apagar"; sleep 2; echo "   $(now) turned off: $(sounds)"; echo "   $(ask rows)"; echo "   $(ask owns)"
}
check_nap() { echo "== nap of 15 s, with the app closed"; ask nap --ei seconds 15; killapp; until_ 30 SOUNDING sounds; quiet; ask rows; }
check_reboot() {
  echo "== own alarm that repeats, after a reboot and without unlocking"; sh_ locksettings set-pin 1234 >/dev/null
  echo "   $(ask own --ei in "${1:-150}" --es days 1,2,3,4,5,6,7 --es name Trabajo) $(now)"; slots; adb reboot; sleep 25; booted || fail "it did not start again"
  echo "   $(now) $(sh_ dumpsys user | grep -m1 -oE 'RUNNING_\w+')"; slots; until_ 240 SOUNDING sounds; echo "   $(now) $(sh_ dumpsys user | grep -m1 -oE 'RUNNING_\w+')"; state; shot reboot; ui
  tapt "Apagar"; sleep 2; echo "   turned off: $(sounds)"; unlock; sleep 5; ask rows; ask owns; slots
}
unlock() { sh_ input keyevent 224; sleep 1; sh_ input swipe 360 1300 360 300; sleep 1; sh_ input text 1234; sh_ input keyevent 66; sleep 2; }

# --- With an account. `friend.ts` has to be running ---------------------------------------------------------------------

# Needs a PIN. On an emulator, `adb emu finger touch 1` is the finger.
enroll() {
  sh_ locksettings set-pin 1234 >/dev/null; unlock
  if [ "$(sh_ getprop ro.build.version.sdk)" -ge 30 ]; then sh_ am start -a android.settings.BIOMETRIC_ENROLL >/dev/null; else sh_ am start -a android.settings.FINGERPRINT_ENROLL >/dev/null; fi
  sleep 4; ui
}
finger() { adb emu finger touch 1 >/dev/null; }
# What the app asks for, answered with `finger` or with `pin`.
approve() {
  sleep 3; shot "ask-$1"; ui | head -6
  if [ "$1" = finger ]; then finger; else tapt "Use PIN" >/dev/null || tapt "Usar PIN" >/dev/null; sleep 2; sh_ input text 1234; sh_ input keyevent 66; fi
  until_ 15 done ask answer || until_ 1 "" ask answer
}
check_link() {
  open_app; case "$(ask state)" in NONE*|CLOSED*) echo "== account: $(ask create)";; esac; ask accept --es secret "$(friend invite)"; approve "${1:-pin}"
  local match; match=$(ask answer | grep -oE '[0-9]+$'); echo "   confirmed from the other side: $(friend "confirm?match=$match")"; until_ 15 "allow=1" ask state
}
check_widen() { open_app; echo "== allowing more, with $1"; ask widen; approve "$1"; }
check_wake() {
  echo "== a friend, with the screen off and the app in the background"; sh_ input keyevent HOME; screen_off; echo "   $(friend "wake?text=Examen") $(now)"
  until_ 20 SOUNDING sounds; now; until_ 10 ringing friend state; sleep 2; shot wake; ui; tapt "Apagar"; until_ 10 stopped friend state; ask awake >/dev/null; lab awake; until_ 10 awake friend state; ask state
}

check_aloud() {
  open_app; echo "== read aloud"; ask aloud; approve finger; screen_off; echo "   $(friend "wake?text=Hoy+es+la+exposicion")"; until_ 20 SOUNDING sounds
  local i; for i in $(seq 1 20); do echo "   $(now) $(sh_ dumpsys audio | grep -cE '(AudioPlaybackConfiguration|^ +ID:).*started.*CONTENT_TYPE_SPEECH') speaking"; sleep 1; done; adb logcat -d -s RingAwake:W | tail -2; ask unlink
}
# The alarm arrives before the permission (D60): linked and woken up in the same breath, with a server that takes `$1` ms to answer.
check_doubt() {
  open_app; [[ "$(ask state)" = *friends=1* ]] && ask unlink; ask accept --es secret "$(friend invite)" >/dev/null; approve finger >/dev/null
  local match; match=$(ask answer | grep -oE '[0-9]+$'); friend "slow?ms=$1" >/dev/null; friend "deaf?on=1" >/dev/null; adb logcat -c
  echo "== in doubt, and the server takes $1 ms: $(friend "confirm?match=$match&${2:-wake=1}") $(now)"
  local i; for i in $(seq 1 20); do adb logcat -d -s RingAwakeSync:I | grep -m1 doubt && break; sleep 1; done
  echo "   $(now) $(sounds)"; sleep 6; echo "   $(now) $(sounds) the friend sees: $(friend state)"; friend "slow?ms=0" >/dev/null; friend "deaf?on=0" >/dev/null; ask rows; ask unlink
}

check_sample() {
  open_app; echo "== sample of a sound: $(ask sample --es tone bells)"; sleep 1; echo "   $(sounds)"; sh_ input keyevent HOME; sleep 2; echo "   out of the screen: $(sounds)"
  open_app; ask sample --es tone rise; sleep 1; lab in --ei seconds 5; until_ 15 "$P/app.ringawake.ring.RingActivity" top; echo "   an alarm instead: $(sounds)"; ask sample; quiet
}

# Freshly linked. Only alarms at a time: with "wake now", `too_soon` looks the same from outside as "not allowed".
check_limit() {
  open_app; echo "== cut down to 06:00-08:00 without network"
  echo "   before, at 12:00: $(friend "at?time=12:00")"; sleep 3; echo "   the friend sees: $(friend state)"
  sh_ svc wifi disable; sh_ svc data disable; sleep 4
  ask limit; sleep 2; echo "   offline: $(ask state)"; echo "   $(ask rows)"
  sh_ svc wifi enable; sh_ svc data enable
  until_ 60 "waiting=false" ask state; echo "   the friend sees: $(friend state)"
  echo "   at 13:00: $(friend "at?time=13:00")"; echo "   at 07:00: $(friend "at?time=07:00")"
}

[ "${BASH_SOURCE[0]}" = "$0" ] || return 0
name=$1; shift
declare -F "check_$name" >/dev/null || fail "there is no check called $name"
alive && "check_$name" "$@"
