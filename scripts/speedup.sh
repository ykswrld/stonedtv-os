#!/usr/bin/env bash
# Extra speed-ups for 1 GB projectors. Every step is reversible (restore.sh).
#   ./speedup.sh 192.168.1.50
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; . "$HERE/lib.sh"
DEV="$(dev_of "${1:?usage: ./speedup.sh <projector-ip>}")"
connect

say "Лента рекомендаций Google: система сама включает её обратно, поэтому убираем для пользователя"
# Reversible: adb shell cmd package install-existing com.google.android.tvrecommendations
ash pm uninstall -k --user 0 com.google.android.tvrecommendations >/dev/null 2>&1 || true

say "Prime Video отключаю (вернуть: pm enable com.amazon.amazonvideo.livingroom)"
ash pm disable-user --user 0 com.amazon.amazonvideo.livingroom >/dev/null 2>&1 || true

say "Netflix: не держится в памяти в фоне (≈100 МБ). Плитка и каст работают как раньше"
# Its boot service only fills the stock launcher's recommendation row, which is gone.
# (its boot receivers cannot be disabled from the shell — that needs root — so: no idle allowlist,
#  no background running, and the service stopped now)
# not watched: switched off entirely (reversible: pm enable com.netflix.ninja)
ash pm disable-user --user 0 com.netflix.ninja >/dev/null 2>&1 || true
ash cmd deviceidle sys-whitelist -com.netflix.ninja >/dev/null 2>&1 || true
ash am stop-service com.netflix.ninja/.NetflixService >/dev/null 2>&1 || true

say "Запрещаю приложениям работать в фоне, когда они закрыты"
for p in $BG_LIMITED; do
  ash cmd appops set "$p" RUN_ANY_IN_BACKGROUND ignore >/dev/null 2>&1 || true
done
# app standby is off on this firmware (every app is bucket 5), so no set-standby-bucket here

say "Анимации системы ×0.5"
ash settings put global window_animation_scale 0.5
ash settings put global transition_animation_scale 0.5
ash settings put global animator_duration_scale 0.5

say "Проверка"
ok="$(ash cmd appops query-op RUN_ANY_IN_BACKGROUND ignore 2>/dev/null | tr '\n' ' ')"
echo "  в фоне запрещено: ${ok:-(ничего — проверь вывод выше)}" >&2
say "Выгружаю закрытые приложения из памяти"
ash am kill-all
say "Готово."
