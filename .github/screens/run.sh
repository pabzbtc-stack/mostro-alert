#!/bin/bash
# Recorre las pantallas principales de la app en el emulador y guarda capturas en shots/.
set -x
P=com.pabz.mostroalert
mkdir -p shots
adb root; sleep 4; adb wait-for-device
# Español y modo oscuro del sistema.
adb shell "setprop persist.sys.locale es-ES; setprop ctl.restart zygote"
sleep 5; adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 2; done
sleep 8
adb shell cmd uimode night yes
adb install -r MostroAlert.apk

shot() { adb exec-out screencap -p > "shots/$1.png"; }
# Centro y extremos de una vista por su id: imprime "x1 y1 x2 y2".
bounds() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
  adb shell cat /sdcard/u.xml > /tmp/u.xml
  python3 - "$1" <<'PY'
import re,sys
s=open('/tmp/u.xml').read()
m=re.search(r'resource-id="com.pabz.mostroalert:id/%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%sys.argv[1], s)
print(*m.groups() if m else "")
PY
}
swipe_right() { read x1 y1 x2 y2 <<<"$(bounds "$1")"; [ -n "$x1" ] || return; y=$(( (y1+y2)/2 )); adb shell input swipe $((x1+30)) $y $((x2-40)) $y 350; }
swipe_left()  { read x1 y1 x2 y2 <<<"$(bounds "$1")"; [ -n "$x1" ] || return; y=$(( (y1+y2)/2 )); adb shell input swipe $((x2-30)) $y $((x1+40)) $y 350; }
hold() { read x1 y1 x2 y2 <<<"$(bounds "$1")"; [ -n "$x1" ] || return; x=$(( (x1+x2)/2 )); y=$(( (y1+y2)/2 )); adb shell input swipe $x $y $x $y 1200; }
tap()  { read x1 y1 x2 y2 <<<"$(bounds "$1")"; [ -n "$x1" ] || return; adb shell input tap $(( (x1+x2)/2 )) $(( (y1+y2)/2 )); }
open() { adb shell am start -n $P/.$1 >/dev/null; sleep ${2:-4}; }
back() { adb shell input keyevent 4; sleep 2; }

open MainActivity 20
# Si aparece algún pop up al arrancar (batería, etc.), se cierra.
shot 00_arranque
back; open MainActivity 6
shot 01_inicio
adb shell input swipe 540 1800 540 700 500; sleep 2
shot 02_inicio_ordenes
adb shell input swipe 540 700 540 1800 500; sleep 1
adb shell input swipe 540 700 540 1800 500; sleep 2
swipe_left priceBox; sleep 10
shot 03_grafico
back
tap currencies; sleep 2
shot 04_popup_moneda
back
tap premium; sleep 2
shot 05_popup_beneficio
back

open AlarmsActivity
shot 06_alertas
open AlarmEditActivity
shot 07_nueva_alerta

open RelaysActivity 12
shot 08_relays
swipe_right summaryCard; sleep 2
shot 09_relays_opciones
back
hold url; sleep 5
shot 10_relay_info
back

open MyOrdersActivity 6
shot 11_ordenes_publicadas
open PublishActivity 4
back
open MyOrdersActivity 6
adb shell input swipe 540 1800 540 600 500; sleep 2
shot 11b_ordenes_abajo
open PublishActivity
shot 12_publicar
open MostrakActivity 6
shot 13_balance
open SettingsActivity
shot 14_ajustes
open NodesActivity 8
shot 15_nodos
open FrequencyActivity
shot 16_frecuencia
open ModeActivity
shot 18_modo
open SoundActivity
shot 17_sonido

# --- Recorrido: crear una orden y programarla ---
tapxy() { adb shell input tap $1 $2; sleep 2; }
tap_text() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml > /tmp/u.xml
  read x y <<<"$(python3 - "$1" <<'PY'
import re,sys
s=open('/tmp/u.xml').read()
for m in re.finditer(r'<node [^>]*>', s):
    n=m.group(0)
    t=re.search(r' text="([^"]*)"', n); d=re.search(r'content-desc="([^"]*)"', n)
    if (t and t.group(1).lower()==sys.argv[1].lower()) or (d and d.group(1).lower()==sys.argv[1].lower()):
        b=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups()
        last=((int(b[0])+int(b[2]))//2, (int(b[1])+int(b[3]))//2)
if 'last' in dir(): print(*last)
PY
)"
  [ -n "$x" ] && adb shell input tap $x $y; sleep 2
}
open MyOrdersActivity 5
tap newOrder; sleep 3
shot 19_popup_nueva
tap chooseBuy; sleep 2
tap next; tap next
shot 20_paso4
tap amountBox; sleep 1
adb shell input text 100; sleep 1
tap_text "Aceptar"
shot 21_importe
tap next; tap next
tap methodsBox; sleep 2
shot 22_metodos
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml > /tmp/u.xml
read x y <<<"$(python3 - <<'PY'
import re
s=open('/tmp/u.xml').read()
m=re.search(r'class="android.widget.CheckedTextView"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', s)
if m:
    b=m.groups(); print((int(b[0])+int(b[2]))//2, (int(b[1])+int(b[3]))//2)
PY
)"
[ -n "$x" ] && adb shell input tap $x $y; sleep 1
tap_text "Aceptar"
tap next
shot 23_paso7
tap actSchedule; sleep 2
shot 24_programar
tap_text "Publicarla cuando BTC baje de…"
adb shell input text 200000; sleep 1
tap_text "Siguiente"
sleep 3
shot 24b_cierre
# Sube un poco la rueda de horas y la de % de subida.
adb shell input swipe 230 900 230 800 300; sleep 1
adb shell input swipe 800 760 800 680 300; sleep 2
shot 24c_cierre_elegido
tap_text "Aceptar"
sleep 4
shot 25_tras_programar
adb shell input swipe 540 1800 540 600 500; sleep 2
shot 26_ordenes_programadas
adb logcat -d -b crash > shots/logcat.txt
ls -la shots
