#!/bin/bash
# Emulator check: real widgets on a 1080x2340 screen, screenshots + taps
P=ro.noraz.nagenda; O=shots; mkdir -p $O
adb shell wm size 1080x2340; adb shell wm density 480
adb shell settings put system time_12_24 24
adb shell service call alarm 3 s16 Europe/Bucharest >/dev/null; adb shell cmd alarm set-timezone Europe/Bucharest || true
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb shell appwidget grantbind --package $P --user 0
adb logcat -c
host(){ n=$1; shift; adb shell am force-stop $P; adb shell am start -W -n $P/.HostActivity "$@" >/dev/null; sleep 9; adb exec-out screencap -p > $O/$n.png; }
top(){ adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity"; }
tapxy(){ # $1 what: date|dot|title  (second row = tomorrow)
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml u.xml
  python3 - "$1" <<'PY'
import re,sys
x=open('u.xml').read()
def b(t):
    m=re.search(r'text="%s"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%t,x); return list(map(int,m.groups()))
w=sys.argv[1]
if w=='clockdate':
    m=re.search(r'resource-id="[^"]*clock_date"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x); a=list(map(int,m.groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2); sys.exit()
t=b('Deșeuri menajere'); y=(t[1]+t[3])//2
if w=='title': print(t[0]+60,y)
if w=='dot': print(t[0]-48,y)
if w=='date':
    d=b('MÂINE'); print((d[0]+d[2])//2,y)
PY
}
# skip Google Calendar's welcome screens, so taps show the real calendar
adb shell monkey -p com.google.android.calendar 1 >/dev/null 2>&1; sleep 8; for i in 1 2 3; do adb shell input tap 995 2170; sleep 2; done; adb shell input tap 540 2080; sleep 6; adb shell input tap 540 2080; sleep 3
adb exec-out screencap -p > $O/cal0.png
host 01_complet_sticla --ez seed true --es place "Luna\ de\ Sus" --es lang ro --es style glass
adb shell dumpsys alarm | grep -A3 "$P" | head -20 > $O/alarm.txt
for w in clockdate date dot title; do
  adb shell am force-stop com.google.android.calendar; adb shell am force-stop $P
  adb shell am start -W -n $P/.HostActivity >/dev/null; sleep 4
  xy=$(tapxy $w); adb shell input tap $xy; sleep 7
  echo "$w @ $xy -> $(top)" | tee -a $O/taps.txt
  adb exec-out screencap -p > $O/tap_$w.png; adb shell input keyevent HOME; sleep 1
done
host 02_complet_grafit_mare --es style graphite --es size large
host 03_agenda_hartie --es style paper --es size normal --es kind agenda --ei h 420 --ez light true
host 04_ceas --es kind weather --ei h 240 --es place "Cluj-Napoca" --es size large
host 041_ceas_scund --es kind weather --ei h 130 --es place Florești --es size normal
host 05_agenda_dinamic_start --es style you --es size normal --es dot start --es kind agenda --ei h 420
host 06_complet_final --es style glass --es dot end --es lang en
adb shell settings put system font_scale 1.3
shoot(){ adb shell am force-stop $P; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 5; for i in 1 2 3 4; do adb exec-out screencap -p > $O/$1_$i.png; adb shell input swipe 540 1900 540 500 700; sleep 1; done; }
host 07_ingust --es lang ro --es dot mid --es size large --ei w 260 --es place "Luna\ de\ Sus"
adb shell am force-stop $P; adb shell am start -W -n $P/.HostActivity --es lang auto --es size normal >/dev/null; sleep 4
adb shell cmd locale set-app-locales $P --user 0 --locales ro-RO; sleep 2
shoot 10_setari
adb shell cmd uimode night yes; sleep 1; shoot 11_setari_dark
adb logcat -d | grep -E "ageNda|AndroidRuntime|FATAL|RemoteViews" | grep -v "D/" | tail -60 > $O/log.txt
adb shell dumpsys jobscheduler | grep -E "JOB #.*$P" > $O/jobs.txt
# all-day events only → the alarm must wait for midnight, not fire in a loop
adb shell pm clear com.android.providers.calendar; adb shell cmd uimode night no
adb install -r -g app/build/outputs/apk/debug/app-debug.apk >/dev/null
host 12_doar_toata_ziua --ez seed true --ez timed false --es lang ro
adb shell dumpsys alarm | grep -B1 -A6 "ro.noraz.nagenda.TICK" | head -40 >> $O/alarm.txt
exit 0
