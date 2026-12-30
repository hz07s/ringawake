# Helpers to test the laboratory in its own emulator, from Git Bash:
#   . android/lab/scripts/emulator.sh        load them
#   start_emulator && booted && prepare      a phone from zero (4 GB of disk, erased when it is closed)
#   stop_emulator                            closes only this one and checks that it is gone
# Port 5590 and always `-s emulator-5590`: other emulators and the adb server belong to other sessions.
export MSYS_NO_PATHCONV=1
SDK="$(cygpath -u "$LOCALAPPDATA")/Android/Sdk"
S="${RINGAWAKE_TMP:-$(cygpath -u "$LOCALAPPDATA")/Temp/ringawake-lab}"; mkdir -p "$S/avd"
WS="$(cygpath -w "$S")"
R="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
APK="$R/lab/build/outputs/apk/release/lab-release.apk"
P=app.ringawake.lab
PORT=5590
SERIAL=emulator-$PORT

adb() { timeout "${T:-30}" "$SDK/platform-tools/adb.exe" -s $SERIAL "$@"; }
sh_() { adb shell "$@" | tr -d '\r'; }

# --- The emulator ---------------------------------------------------------------------------------------------

# A device of its own, so that those of other projects are not touched. Needs the image of Android 17 with Google Play.
make_avd() {
  [ -z "$OLD" ] || { make_old_avd; return; }
  mkdir -p "$S/avd/lab.avd"
  printf 'avd.ini.encoding=UTF-8\npath=%s\\avd\\lab.avd\ntarget=android-37.1\n' "$WS" > "$S/avd/lab.ini"
  cat > "$S/avd/lab.avd/config.ini" <<'C'
PlayStore.enabled=true
abi.type=x86_64
avd.ini.displayname=lab
avd.ini.encoding=UTF-8
disk.dataPartition.size=4G
hw.audioInput=yes
hw.battery=yes
hw.cpu.arch=x86_64
hw.cpu.ncore=2
hw.gpu.enabled=yes
hw.gpu.mode=auto
hw.keyboard=yes
hw.lcd.density=280
hw.lcd.height=1600
hw.lcd.width=720
hw.ramSize=2048
image.sysdir.1=system-images\android-37.1\google_apis_playstore_ps16k\x86_64\
tag.id=google_apis_playstore
tag.display=Google APIs PlayStore
target=android-37.1
vm.heapSize=256
C
}
# Android 9, from the official image unpacked in a folder: export RINGAWAKE_OLD=/c/…/x86_64 before loading this file.
OLD="${RINGAWAKE_OLD:-}"
AVD=lab; [ -z "$OLD" ] || AVD=old
make_old_avd() {
  mkdir -p "$S/avd/old.avd"
  printf 'avd.ini.encoding=UTF-8\npath=%s\\avd\\old.avd\ntarget=android-28\n' "$WS" > "$S/avd/old.ini"
  cat > "$S/avd/old.avd/config.ini" <<C
abi.type=x86_64
avd.ini.displayname=old
avd.ini.encoding=UTF-8
disk.dataPartition.size=2G
hw.audioInput=yes
hw.battery=yes
hw.cpu.arch=x86_64
hw.cpu.ncore=2
hw.gpu.enabled=yes
hw.gpu.mode=auto
hw.keyboard=yes
hw.lcd.density=280
hw.lcd.height=1600
hw.lcd.width=720
hw.ramSize=2048
image.sysdir.1=$(cygpath -w "$OLD")\\
tag.id=google_apis
target=android-28
vm.heapSize=256
C
}
# What the phone plays goes to a file: with `heard`, it proves that there was sound and not only that somebody asked for it.
start_emulator() {
  local pids; pids=$(emulator_pids) || return 1
  [ -z "$pids" ] || { echo "STOP: there is already an emulator on port $PORT (process $pids)" >&2; return 1; }
  [ -f "$S/avd/$AVD.ini" ] || make_avd
  ANDROID_AVD_HOME="$WS\\avd" QEMU_AUDIO_DRV=wav QEMU_WAV_PATH="$WS\\emu.wav" nohup "$SDK/emulator/emulator.exe" -avd $AVD ${OLD:+-sysdir "$(cygpath -w "$OLD")"} -no-window -audio wav \
    -no-boot-anim -gpu swiftshader_indirect -memory 2048 -cores 2 -no-snapshot -read-only -port $PORT > "$S/emu.log" 2>&1 &
}
# Windows processes of the emulator of this port. It fails, instead of saying "none", if they cannot be listed.
emulator_pids() {
  local out; out=$(timeout 40 pwsh -NoProfile -Command "\$ErrorActionPreference='Stop'; Get-CimInstance Win32_Process | Where-Object { \$_.Name -match '^(emulator|qemu-system)' -and \$_.CommandLine -match '-port $PORT(\s|\$)' } | ForEach-Object ProcessId; 'listed'" | tr -d '\r' | tr '\n' ' ')
  case "$out" in *listed*) echo ${out%listed*};; *) echo "STOP: the processes of Windows could not be listed" >&2; return 1;; esac
}
# Asking it to close is not enough: a frozen one says yes and goes on using memory.
stop_emulator() {
  T=15 adb emu kill
  local i pids; for i in $(seq 1 10); do pids=$(emulator_pids) || return 1; [ -z "$pids" ] && { echo "emulator closed"; return 0; }; sleep 3; done
  echo "STOP: the emulator of port $PORT is still open (process $pids). If you started it: taskkill /F /T /PID <process>" >&2; return 1
}
# It answers and its clock goes forward. A frozen emulator, or one stopped by the PC going to sleep, would make every wait useless.
alive() {
  local a b; a=$(T=10 sh_ date +%s 2>/dev/null); [[ $a =~ ^[0-9]+$ ]] || { echo "STOP: the emulator $SERIAL does not answer" >&2; return 1; }
  sleep 2; b=$(T=10 sh_ date +%s 2>/dev/null); [[ $b =~ ^[0-9]+$ ]] || { echo "STOP: the emulator $SERIAL stopped answering" >&2; return 1; }
  [ "$b" -gt "$a" ] || { echo "STOP: the clock of the emulator $SERIAL does not go forward ($a, then $b)" >&2; return 1; }
}
booted() { local i; for i in $(seq 1 60); do [ "$(T=5 sh_ getprop sys.boot_completed 2>/dev/null)" = 1 ] && return 0; sleep 3; done; return 1; }
# The first minutes everything arrives late because of the setup of Google Play: measuring then says nothing.
settled() { local i; for i in $(seq 1 30); do [ "$(sh_ uptime | sed -E "s/.*average: ([0-9]+).*/\1/")" -lt 3 ] && return 0; sleep 5; done; return 1; }
prepare() {
  # Without network Google Play does not update itself, which saturates the phone. And ringing must not need it.
  sh_ cmd connectivity airplane-mode enable
  T=180 adb install -r -g "$(cygpath -w "$APK")" || { echo "STOP: the app could not be installed" >&2; return 1; }
  sh_ settings put system screen_off_timeout 30000
  sh_ am start -W -n $P/.MainActivity >/dev/null
}

# --- The app -----------------------------------------------------------------------------------------------------

lab() { local a=$1; shift; adb shell am broadcast -n $P/.AdbReceiver -a "$a" "$@" >/dev/null; }
report() { adb logcat -c -b main; lab report; sleep 1.5; adb logcat -d -v raw -s RingAwakeLab:I | tr -d '\r' | grep -v '^-----'; }
tries() { report | sed -n '/^PRUEBAS SUELTAS/,/^$/p'; }
last() { tries | grep -E '^[0-9]+\.' | tail -1; }
killapp() { sh_ input keyevent HOME; sleep 1; sh_ am kill $P; sleep 1; echo "process after closing: [$(sh_ pidof $P)]"; }
screen_off() { [ "$(sh_ dumpsys power | grep -m1 -oE 'mWakefulness=\w+')" = mWakefulness=Asleep ] || sh_ input keyevent 223; }
# With an alarm in the next hour (`min_time_to_alarm`) Android refuses to enter deep idle: to prove that an alarm leaves it, set it for later.
idle() { sh_ dumpsys battery unplug; screen_off; sh_ dumpsys deviceidle force-idle; }
unidle() { sh_ dumpsys deviceidle unforce >/dev/null; sh_ dumpsys battery reset; }

# --- What is really happening ---------------------------------------------------------------------------------------

now() { sh_ date +%H:%M:%S; }
players() { sh_ dumpsys audio | grep -E "(AudioPlaybackConfiguration|^ +ID:).*USAGE_ALARM" | grep -oE "u/pid:\S+|state:\w+|mutedState:\S+" | tr '\n' ' '; echo; }
volume() { sh_ cmd media_session volume --stream 4 --get | grep -oE "volume is .*"; }
wake() { sh_ dumpsys power | grep -m1 -oE "mWakefulness=\w+"; }
top() { sh_ dumpsys activity activities | grep -m1 -oE "(topResumedActivity=|mResumedActivity: ).*" | grep -oE "[a-z.]+/[A-Za-z.]+"; }
slots() { sh_ dumpsys alarm | grep -A3 "Alarm{.*$P" | grep -oE "origWhen=[0-9-]+ [0-9:.]+"; }
shot() { adb exec-out screencap -p > "$S/$1.png"; }
# After `stop_emulator` (before, the file is locked): each stretch in which the speaker of the phone got sound.
heard() { python "$(cygpath -w "$R/lab/scripts/heard.py")" "$WS\\emu.wav"; }
ui() { adb exec-out uiautomator dump /dev/tty 2>/dev/null | grep -oE ' (text|content-desc)="[^"]+"[^>]*bounds="[^"]+"' | sed -E 's/ (text|content-desc)="([^"]+)".*bounds="([^"]+)"/\2 | \3/'; }
tapt() { local r; r=$(ui | grep -E "^$1" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]$' | grep -oE '[0-9]+' | tr '\n' ' '); set -- $r; [ -z "$4" ] && { echo "not found"; return 1; }; sh_ input tap $((($1+$3)/2)) $((($2+$4)/2)); }
state() { echo "$(now) $(wake) idle=$(sh_ dumpsys deviceidle get deep) top=$(top) | $(volume) | $(players)"; }
