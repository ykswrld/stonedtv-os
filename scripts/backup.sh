#!/usr/bin/env bash
# Saves what Cube OS changes: enabled/disabled packages, home, browser and the settings it touches.
#   ./backup.sh 192.168.1.50[:5555]
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; . "$HERE/lib.sh"
DEV="$(dev_of "${1:?usage: ./backup.sh <projector-ip>}")"
ROOT="$(cd "$HERE/.." && pwd)"
connect
DIR="$(backup_dir)"
STAMP="$(date +%Y-%m-%d_%H%M%S)"
mkdir -p "$DIR/$STAMP"

ash pm list packages -e | sed 's/package://' | sort >"$DIR/$STAMP/enabled.txt"
ash pm list packages -d | sed 's/package://' | sort >"$DIR/$STAMP/disabled.txt"
ash pm list packages -3 | sed 's/package://' | sort >"$DIR/$STAMP/user-apps.txt"
ash cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -1 >"$DIR/$STAMP/home.txt"
ash cmd role get-role-holders --user 0 android.app.role.BROWSER >"$DIR/$STAMP/browser.txt" 2>/dev/null || true
for k in $GLOBAL_KEYS; do echo "$k=$(ash settings get global "$k")"; done >"$DIR/$STAMP/settings.txt"
for k in $SECURE_KEYS; do echo "$k=$(ash settings get secure "$k")"; done >"$DIR/$STAMP/secure.txt"
ash getprop ro.serialno >"$DIR/$STAMP/serial.txt" || true

# The very first backup is the factory state restore.sh goes back to — unless the projector is
# visibly Cube-changed already (e.g. its backup sits under an old IP): then a new "factory" copy
# would make restore re-enable nothing.
if [[ ! -e "$DIR/original" ]]; then
  HOME_NOW="$(cat "$DIR/$STAMP/home.txt")"
  CHANGED="$(grep -vE '^\s*(#|$)' "$HERE/debloat.txt" | awk '{print $1}' | grep -cxFf "$DIR/$STAMP/disabled.txt" || true)"
  if [[ "${CUBE_NEW_ORIGINAL:-0}" != 1 && ( "$HOME_NOW" == os.cube.launcher/* || "${CHANGED:-0}" -ge 3 ) ]]; then
    warn "Проектор уже изменён Cube OS (дом: $HOME_NOW, отключено из debloat.txt: ${CHANGED:-0}), а заводской копии для него нет — новую не создаю."
    warn "Перенеси прежнюю папку в backups/$(basename "$DIR") или запусти с CUBE_NEW_ORIGINAL=1"
  else
    ln -s "$STAMP" "$DIR/original"
  fi
fi

# Values install.sh itself writes: a key that already holds one is not at its factory value.
cube_value() {  # <key> <value>
  case "$1=$2" in
    private_dns_mode=hostname|private_dns_specifier=dns.adguard-dns.com|*_scale=0.5|attentive_timeout=14400000|\
    location_mode=0|wifi_scan_always_enabled=0|*=*rukeyboard*) return 0 ;;
  esac
  return 1
}
if [[ -e "$DIR/original" ]]; then
  # Backups from before serial.txt existed: record it once, so backup_dir finds this folder after an IP change.
  [[ -f "$DIR/original/serial.txt" ]] || cp "$DIR/$STAMP/serial.txt" "$DIR/original/serial.txt"
  # Keys added to GLOBAL_KEYS/SECURE_KEYS after the original backup: backup.sh runs before install.sh
  # changes anything and a new key comes with the install step that changes it, so the value seen
  # now is still the factory one — add each missing key once.
  for f in settings.txt secure.txt; do
    [[ -f "$DIR/original/$f" ]] || : >"$DIR/original/$f"
    while IFS='=' read -r k v; do
      [[ -n "$k" ]] || continue
      grep -q "^$k=" "$DIR/original/$f" && continue
      if cube_value "$k" "$v"; then
        warn "в заводской копии нет $k, а сейчас стоит значение Cube ($v) — допиши заводское в backups/$(basename "$DIR")/original/$f вручную"
        continue
      fi
      echo "$k=$v" >>"$DIR/original/$f"
    done <"$DIR/$STAMP/$f"
  done
fi
echo "  резервная копия: backups/$(basename "$DIR")/$STAMP" >&2
