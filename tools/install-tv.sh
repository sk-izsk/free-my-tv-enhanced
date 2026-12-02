#!/bin/bash
# Installs FreeMyTV.apk on a TV without waking what's on its HDMI ports.
# An install kills Free My TV while it is the screen in front, and Android then falls back to the TV's own Live TV app,
# which tunes the last input (a PS5 on HDMI turns on through HDMI-CEC). So TV Settings goes in front first, and the
# home screen comes back after. No key is sent to the TV.
# [custom]
set -e
ip=${1:?usage: tools/install-tv.sh <TV IP> [apk]}
apk=${2:-FreeMyTV.apk}
tv="$ip:5555"
adb connect "$tv" >/dev/null
adb -s "$tv" shell am start -a android.settings.SETTINGS >/dev/null
sleep 1
adb -s "$tv" install -r -d "$apk" | tail -1
sleep 2
adb -s "$tv" shell am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null
