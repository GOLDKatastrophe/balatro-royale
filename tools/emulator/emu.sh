#!/bin/zsh
# Second-screen tests on the ayn_thor emulator (see README.md).
#
#   emu.sh setup [GAME]   install the debug build plus the test stub, or GAME (your own Balatro.love)
#   emu.sh play           start the game from the launcher
#   emu.sh snap NAME      show snapshots/NAME.json on the panel (stub only); "none" clears it
#   emu.sh panel FILE     screenshot the second screen to FILE (.png)
#   emu.sh main FILE      screenshot the main screen to FILE (.png)
#   emu.sh prefs [SIZE] [HANDS]   larger text 0 Off, 1 Large, 2 Extra large; hands 0 Full, 1 Compact, 2 Off
#
# EMU picks the device (default emulator-5556).
set -e
HERE=${0:A:h}
ROOT=${HERE:h:h}
APK=$ROOT/app/build/outputs/apk/normalNoRecord/debug/app-normal-noRecord-debug.apk
OUT=$ROOT/build/emulator
EMU=${EMU:-emulator-5556}
PKG=dev.balatroroyale
e() { adb -s $EMU "$@"; }
ra() { e shell "run-as $PKG sh -c '$1'"; }
mkdir -p $OUT

case $1 in
setup)
  game=${2:-}
  if [ -z "$game" ]; then
    rm -f $OUT/stub.love
    (cd $HERE/stub && zip -q -X $OUT/stub.love conf.lua main.lua version.jkr)
    game=$OUT/stub.love
  fi
  e install -r $APK >/dev/null
  e shell settings put secure immersive_mode_confirmations confirmed
  e push $game /data/local/tmp/game.love >/dev/null
  ra 'mkdir -p files/game files/save/Balatro && cp /data/local/tmp/game.love files/game/Balatro.love && chmod 600 files/game/Balatro.love'
  e shell rm /data/local/tmp/game.love ;;
play)
  e shell am force-stop $PKG
  e shell am start -n $PKG/.SetupActivity >/dev/null; sleep 3
  e shell input tap 412 712; sleep 2
  # First run asks about Steam Cloud: play without it.
  e shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1 || true
  if e shell cat /data/local/tmp/ui.xml | grep -q 'Play without cloud saves'; then e shell input tap 960 742; fi
  sleep 6 ;;
snap)
  if [ "$2" = none ]; then ra 'rm -f files/save/Balatro/royale_test_snapshot.json'
  else
    e push $HERE/snapshots/$2.json /data/local/tmp/snap.json >/dev/null
    ra 'cp /data/local/tmp/snap.json files/save/Balatro/royale_test_snapshot.json'
  fi
  sleep 2 ;;
panel)
  # screencap only sees the main display; the emulator console can capture the second.
  rm -rf $OUT/shot; mkdir -p $OUT/shot
  e emu screenrecord screenshot --display 1 $OUT/shot >/dev/null
  mv $OUT/shot/*.png $2 ;;
main)
  e exec-out screencap -p > $2 ;;
prefs)
  e shell am force-stop $PKG
  cat > $OUT/settings.xml <<X
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <int name="panel_size" value="$(( ${2:-0} + 1 ))" />
    <int name="panel_hands_mode" value="${3:-0}" />
    <boolean name="panel_descriptions" value="true" />
    <boolean name="panel_dim" value="false" />
    <boolean name="panel_crt" value="false" />
</map>
X
  e push $OUT/settings.xml /data/local/tmp/settings.xml >/dev/null
  ra 'mkdir -p shared_prefs && cp /data/local/tmp/settings.xml shared_prefs/settings.xml' ;;
*)
  sed -n '2,13p' $0; exit 1 ;;
esac
