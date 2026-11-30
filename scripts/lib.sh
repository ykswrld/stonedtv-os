# Shared helpers for the StonedTV_OS scripts. Source it: . "$(dirname "$0")/lib.sh"
# Every adb shell call goes through ash(), which never reads the caller's stdin —
# inside `while read … done <file` loops a bare `adb shell` would swallow the rest of the file.

say()  { printf '\033[1m▸ %s\033[0m\n' "$*" >&2; }
warn() { printf '\033[33m! %s\033[0m\n' "$*" >&2; }

# dev_of <ip[:port]> → ip:port
dev_of() { [[ "$1" == *:* ]] && echo "$1" || echo "$1:5555"; }

ash() { adb -s "$DEV" shell "$@" </dev/null | tr -d '\r'; }

# connect: fails loudly (instead of hanging forever) when the projector is off,
# the IP changed or the "Allow debugging?" prompt was not confirmed on screen.
connect() {
  adb connect "$DEV" 2>&1 | grep -qE 'connected to|already connected' \
    || { warn "Не подключился к $DEV — проектор включён, отладка по сети включена, IP верный?"; exit 1; }
  local _
  for _ in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
    [[ "$(adb -s "$DEV" get-state 2>/dev/null)" == device ]] && return 0
    sleep 1
  done
  warn "$DEV: $(adb -s "$DEV" get-state 2>&1) — подтверди «Разрешить отладку» на экране проектора и запусти снова"
  exit 1
}

# Apps Cube OS installs (restore.sh --remove uninstalls these unless they were there before).
CUBE_APPS="os.cube.launcher org.smarttube.stable ru.yourok.torrserve.silo com.phlox.tvwebbrowser com.limelight
org.videolan.vlc io.github.jqssun.airplay app.mpvnova.player org.liskovsoft.androidtv.rukeyboard
org.localsend.localsend_app ru.radiationx.anilibria.app.tv"

# Background-restricted by speedup.sh (RUN_ANY_IN_BACKGROUND ignore). Not here, on purpose:
#   TorrServe (streams while the player runs), SmartTube (phone-link casting needs its
#   background receiver), AirPlay/LocalSend (must listen while closed), katniss (voice).
BG_LIMITED="com.netflix.ninja com.phlox.tvwebbrowser org.videolan.vlc com.limelight
ru.radiationx.anilibria.app.tv de.benzac.msx com.android.vending"

# Settings Cube OS changes — backup.sh saves them, restore.sh puts them back.
GLOBAL_KEYS="private_dns_mode private_dns_specifier window_animation_scale transition_animation_scale animator_duration_scale wifi_scan_always_enabled"
SECURE_KEYS="default_input_method enabled_input_methods attentive_timeout location_mode"

# backup_dir → this projector's backup folder. Found by serial (backup.sh saves original/serial.txt),
# so a new DHCP address does not start a fresh "factory" backup from the already-changed state.
# Falls back to ip_port when the serial is empty/generic or no folder has it yet. Call after connect.
backup_dir() {
  local s d
  s="$(ash getprop ro.serialno)" || s=
  case "$s" in ''|unknown|0123456789ABCDEF|0123456789abcdef|00000000*) s= ;; esac
  if [[ -n "$s" ]]; then
    for d in "$ROOT"/backups/*; do
      if [[ -f "$d/original/serial.txt" && "$(cat "$d/original/serial.txt")" == "$s" ]]; then
        echo "$d"; return 0
      fi
    done
  fi
  echo "$ROOT/backups/$(echo "$DEV" | tr ':.' '__')"
}
