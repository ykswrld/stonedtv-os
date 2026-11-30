#!/usr/bin/env bash
# Puts the projector back the way it was before the first ./install.sh.
#   ./restore.sh 192.168.1.50            restore, keep the installed apps
#   ./restore.sh 192.168.1.50 --remove   also uninstall everything Cube OS installed
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; . "$HERE/lib.sh"
DEV="$(dev_of "${1:?usage: ./restore.sh <projector-ip> [--remove]}")"
ROOT="$(cd "$HERE/.." && pwd)"
connect
DIR="$(backup_dir)"
ORIG="$DIR/original"
[[ -d "$ORIG" ]] || { warn "Нет резервной копии в $DIR — нечего восстанавливать"; exit 1; }

say "Включаю отключённые пакеты"
# Everything that was enabled at factory state and is disabled now.
CURRENT_DISABLED="$(ash pm list packages -d | sed 's/package://')"
n=0
while read -r pkg; do
  [[ -n "$pkg" ]] || continue
  if grep -qx "$pkg" <<<"$CURRENT_DISABLED"; then echo "  + $pkg" >&2; ash pm enable "$pkg" >/dev/null || true; n=$((n+1)); fi
done <"$ORIG/enabled.txt"
echo "  включено: $n" >&2

say "Откатываю speedup.sh"
ash cmd package install-existing com.google.android.tvrecommendations >/dev/null 2>&1 || true
for p in $BG_LIMITED org.smarttube.stable; do
  ash cmd appops set "$p" RUN_ANY_IN_BACKGROUND default >/dev/null 2>&1 || true
done
ash pm enable com.netflix.ninja >/dev/null 2>&1 || true
ash cmd deviceidle sys-whitelist +com.netflix.ninja >/dev/null 2>&1 || true

say "Возвращаю настройки"
put_back() {   # <namespace> <file>
  [[ -f "$2" ]] || return 0
  while IFS='=' read -r k v; do
    [[ -n "$k" ]] || continue
    if [[ "$v" == "null" || -z "$v" ]]; then ash settings delete "$1" "$k" >/dev/null || true
    else ash settings put "$1" "$k" "'$v'" >/dev/null || true; fi
  done <"$2"
}
put_back global "$ORIG/settings.txt"
put_back secure "$ORIG/secure.txt"

say "Возвращаю клавиатуру"
IME="$(grep '^default_input_method=' "$ORIG/secure.txt" 2>/dev/null | cut -d= -f2- || true)"
[[ -z "$IME" || "$IME" == null || "$IME" == *rukeyboard* ]] && IME=com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
ash ime enable "$IME" >/dev/null 2>&1 || true
ash ime set "$IME" >/dev/null 2>&1 || true
ash ime disable org.liskovsoft.androidtv.rukeyboard/com.liskovsoft.leankeyboard.ime.LeanbackImeService >/dev/null 2>&1 || true

say "Возвращаю браузер по умолчанию"
B="$(head -1 "$ORIG/browser.txt" 2>/dev/null || true)"
ash cmd role remove-role-holder --user 0 android.app.role.BROWSER com.phlox.tvwebbrowser >/dev/null 2>&1 || true
[[ -n "$B" ]] && ash cmd role add-role-holder --user 0 android.app.role.BROWSER "$B" >/dev/null 2>&1 || true

say "Возвращаю заводской лаунчер"
# the stock home must be enabled BEFORE anything else becomes home or Cube is removed — and first of
# all here, so a later failure still leaves the projector with a working home screen
ash pm enable com.google.android.tvlauncher >/dev/null 2>&1 || true
HOME_ACT="$(cat "$ORIG/home.txt" 2>/dev/null || true)"
[[ "$HOME_ACT" == */* && "$HOME_ACT" != os.cube.launcher/* ]] || HOME_ACT=com.google.android.tvlauncher/.MainActivity
ash cmd package set-home-activity "$HOME_ACT" >/dev/null 2>&1 || warn "не получилось назначить $HOME_ACT домашним экраном"
ash pm revoke os.cube.launcher android.permission.WRITE_SECURE_SETTINGS >/dev/null 2>&1 || true
ash cmd notification disallow_listener os.cube.launcher/os.cube.launcher.MediaWatch >/dev/null 2>&1 || true
# grep -v finds nothing when Cube's AniWatch is the only entry (the usual case) — that is not an error
A11Y="$(ash settings get secure enabled_accessibility_services | tr ':' '\n' | { grep -v '^os\.cube\.launcher/' || true; } | paste -sd: -)"
if [[ -z "$A11Y" || "$A11Y" == null ]]; then ash settings delete secure enabled_accessibility_services >/dev/null 2>&1 || true; ash settings put secure accessibility_enabled 0 >/dev/null 2>&1 || true
else ash settings put secure enabled_accessibility_services "'$A11Y'" >/dev/null 2>&1 || true; fi

if [[ "${2:-}" == "--remove" ]]; then
  if [[ "$(ash cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -1)" == os.cube.launcher/* ]]; then
    warn "Заводской лаунчер не стал домашним — Cube не удаляю, иначе проектор останется без главного экрана"
    CUBE_APPS="${CUBE_APPS/os.cube.launcher/}"
  fi
  say "Удаляю приложения Cube OS"
  for p in $CUBE_APPS; do
    grep -qx "$p" "$ORIG/user-apps.txt" && continue   # was there before Cube OS — keep it
    if ash pm uninstall "$p" >/dev/null 2>&1; then echo "  − $p" >&2; fi
  done
fi
say "Готово. Нажми Home на пульте; для полной чистоты перезагрузи проектор."
