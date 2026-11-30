#!/usr/bin/env bash
# StonedTV_OS: installs the launcher and the ad-free app set on the projector over Wi-Fi ADB,
# disables the clutter and turns on system-wide ad blocking. Safe to re-run: only apps whose
# version changed are reinstalled, so nothing that is playing gets killed for no reason.
#
#   ./install.sh 192.168.1.50                  full install / update
#   ./install.sh 192.168.1.50 --dry            show what would change, change nothing
#   ./install.sh 192.168.1.50 --no-dns         skip AdGuard DNS (networks that block port 853)
#   ./install.sh 192.168.1.50 --compile        also AOT-compile the big apps (a few minutes, run when idle)
#   ./install.sh 192.168.1.50 --force          reinstall every app even if the version is the same
#   GITHUB_TOKEN=…  ./install.sh …             optional: avoids GitHub's 60 requests/hour limit
#
# Everything here is reversible with ./restore.sh.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; . "$HERE/lib.sh"
IP="${1:?usage: ./install.sh <projector-ip> [--dry] [--no-dns] [--compile] [--force]}"; shift
DRY=0; DNS=1; COMPILE=0; FORCE=0
for a in "$@"; do case "$a" in
  --dry) DRY=1 ;; --no-dns) DNS=0 ;; --compile) COMPILE=1 ;; --force) FORCE=1 ;;
  *) warn "неизвестный флаг: $a"; exit 2 ;;
esac; done
ROOT="$(cd "$HERE/.." && pwd)"
CACHE="$ROOT/.apk-cache"
mkdir -p "$CACHE"
run() { if [[ $DRY == 1 ]]; then echo "  (dry) adb shell $*" >&2; else ash "$@"; fi; }

# ── connect ──────────────────────────────────────────────────────────────
DEV="$(dev_of "$IP")"
say "Подключаюсь к $DEV"
connect
ABI="$(ash getprop ro.product.cpu.abi)"; MODEL="$(ash getprop ro.product.model)"; SDK="$(ash getprop ro.build.version.sdk)"
echo "  $MODEL · Android API $SDK · $ABI" >&2
case "$ABI" in arm64-v8a) ARCH=arm64-v8a ;; *) ARCH=armeabi-v7a ;; esac

# ── backup before touching anything ──────────────────────────────────────
[[ $DRY == 1 ]] || "$HERE/backup.sh" "$DEV"

# ── download apps ────────────────────────────────────────────────────────
# fetch <url> → cached path. Cache key is <tag>_<file> (release assets often have no version
# in the name). Downloads go to .part and are kept only if they are a valid zip/APK.
fetch() {
  local url=$1 name f
  name="$(awk -F/ '{print $(NF-1)"_"$NF}' <<<"$url")"; f="$CACHE/$name"
  if [[ ! -s "$f" ]]; then
    if [[ $DRY == 1 ]]; then echo "  (dry) скачал бы $url" >&2; return 0; fi
    if curl -fsSL --retry 3 --connect-timeout 15 -o "$f.part" "$url" && unzip -tq "$f.part" >/dev/null 2>&1; then
      mv "$f.part" "$f"
    else rm -f "$f.part"; warn "скачивание не удалось: $url"; return 0; fi
  fi
  echo "$f"
}

# gh_assets <owner/repo> → download URLs of the latest release. API first (token optional),
# then the public HTML pages, which have no 60/hour limit.
gh_assets() {
  local repo=$1 urls='' tag auth=()
  [[ -n "${GITHUB_TOKEN:-}" ]] && auth=(-H "Authorization: Bearer $GITHUB_TOKEN")
  urls="$(curl -fsSL ${auth[@]+"${auth[@]}"} "https://api.github.com/repos/$repo/releases/latest" 2>/dev/null \
        | grep -oE '"browser_download_url": *"[^"]+"' | cut -d'"' -f4)" || true
  if [[ -z "$urls" ]]; then
    tag="$(curl -fsI -o /dev/null -w '%{redirect_url}' "https://github.com/$repo/releases/latest" 2>/dev/null)" || true
    tag="${tag##*/}"
    if [[ -n "$tag" && "$tag" != latest ]]; then
      urls="$(curl -fsSL "https://github.com/$repo/releases/expanded_assets/$tag" 2>/dev/null \
            | grep -oE "/$repo/releases/download/[^\"]+" | sed 's#^#https://github.com#')" || true
    fi
  fi
  echo "$urls"
}

# github_apk <owner/repo> <regex for the asset name> → cached path, or nothing (never aborts)
github_apk() {
  local url
  url="$(gh_assets "$1" | grep -E '\.apk$' | grep -E "$2" | head -1)" || true
  [[ -n "$url" ]] || { warn "не нашёл APK в $1 — пропускаю"; return 0; }
  fetch "$url"
}
vlc_apk() {
  local name
  name="$(curl -fsSL https://get.videolan.org/vlc-android/last/ 2>/dev/null | grep -oE "VLC-Android-[0-9.]+-$ARCH\.apk" | head -1)" || true
  [[ -n "$name" ]] || { warn "VLC: не нашёл версию — пропускаю"; return 0; }
  fetch "https://get.videolan.org/vlc-android/last/$name"
}
# AniLiberty: the repo has mobile and TV releases and "latest" is mobile, so take the newest tv-* tag
aniliberty_apk() {
  local tag
  tag="$(git ls-remote --refs --tags https://github.com/anilibria/anilibria-app 'refs/tags/tv-*' 2>/dev/null \
        | sed 's#.*/##' | sort -V | tail -1)" || true
  [[ -n "$tag" ]] || tag=tv-1.3.2
  fetch "https://github.com/anilibria/anilibria-app/releases/download/$tag/AniLiberty_TV_v${tag#tv-}.apk"
}

say "Скачиваю приложения (кэш: .apk-cache)"
APKS=()
add() { [[ -n "$1" ]] && APKS+=("$1"); return 0; }
add "$(github_apk yuliskov/SmartTube "SmartTube_stable_.*_$ARCH\.apk")"            # YouTube без рекламы
add "$(github_apk truefedex/tv-bro 'generic-geckoExcluded\.apk')"                  # браузер на системном WebView
add "$(github_apk moonlight-stream/moonlight-android 'app-nonRoot-release\.apk')"  # игры с ПК
add "$(github_apk jqssun/android-airplay-server 'app-release\.apk')"               # AirPlay с iPhone/Mac, бесплатно
add "$(github_apk yuliskov/LeanKeyboard 'LeanKeyboard_.*playstore_r\.apk')"        # клавиатура для пульта
add "$(github_apk localsend/localsend "android-$( [[ $ARCH == arm64-v8a ]] && echo arm64v8 || echo arm32v7 )\.apk")"  # файлы с iPhone/Mac/Windows
add "$(aniliberty_apk)"                                                            # аниме: AniLiberty TV, без рекламы
add "$(vlc_apk)"                                                                   # запасной плеер
add "$ROOT/launcher/app/build/outputs/apk/release/app-release.apk"                 # наш лаунчер

# version of an APK file / of the installed package (empty if unknown)
AAPT="$(ls -d /opt/homebrew/share/android-commandlinetools/build-tools/*/aapt2 "${ANDROID_HOME:-/nonexistent}"/build-tools/*/aapt2 2>/dev/null | tail -1)" || true
apk_info() { [[ -x "$AAPT" ]] && "$AAPT" dump badging "$1" 2>/dev/null | sed -nE "s/^package: name='([^']+)' versionCode='([^']+)'.*/\1 \2/p" | head -1; return 0; }
dev_ver()  { ash dumpsys package "$1" | sed -nE 's/.*versionCode=([0-9]+).*/\1/p' | head -1; }

say "Устанавливаю"
for a in "${APKS[@]}"; do
  [[ -f "$a" && -s "$a" ]] || { warn "пропускаю: $a (нет файла)"; continue; }
  pkg=; ver=; read -r pkg ver <<<"$(apk_info "$a")" || true
  if [[ $FORCE == 0 && -n "${pkg:-}" && "$(dev_ver "$pkg")" == "${ver:-x}" ]]; then
    echo "  = $(basename "$a")  (уже эта версия)" >&2; continue
  fi
  echo "  + $(basename "$a")" >&2
  [[ $DRY == 1 ]] && continue
  # no -g: apps ask for camera/mic/location themselves, nothing is granted silently
  adb -s "$DEV" install -r "$a" </dev/null >/dev/null 2>"$CACHE/.err" \
    || warn "не установился $(basename "$a"): $(tail -1 "$CACHE/.err")"
done

# ── launcher becomes Home; the sleep timer gets its one permission ───────
if [[ $DRY == 1 || -n "$(ash pm path os.cube.launcher 2>/dev/null)" ]]; then
  say "Ставлю StonedTV_OS лаунчером по умолчанию"
  run cmd package set-home-activity os.cube.launcher/.MainActivity || warn "не получилось назначить домашний экран"
  # This firmware has no device admin, so the timer uses attentive_timeout (Settings.Secure).
  run pm grant os.cube.launcher android.permission.WRITE_SECURE_SETTINGS || warn "таймер сна не получил доступ"
  # «Продолжить»: the launcher reads what is playing (titles + positions only, stays on the projector)
  run cmd notification allow_listener os.cube.launcher/os.cube.launcher.MediaWatch || warn "полка «Продолжить» не получила доступ"
  # Note: this firmware clears the accessibility list on every HOME press; the launcher puts AniWatch
  # back itself (MediaWatch.ensureAniWatch, and right before it opens AniLiberty).
  # AniLiberty has no media session: a reader limited to its player (title · episode · time), see AniWatch.kt
  A11Y="$(ash settings get secure enabled_accessibility_services)"
  case "$A11Y" in null|'') A11Y= ;; esac   # unset key reads "null" — the normal state after HOME
  [[ "$A11Y" == *os.cube.launcher/* ]] \
    || run settings put secure enabled_accessibility_services "'${A11Y:+$A11Y:}os.cube.launcher/os.cube.launcher.AniWatch'"
  run settings put secure accessibility_enabled 1
  run cmd package compile -m speed -f os.cube.launcher >/dev/null 2>&1 || true
else
  warn "лаунчер не установлен — домашний экран, таймер сна и «Продолжить» не трогаю"
fi

say "Браузер по умолчанию — TV Bro; камеру и геолокацию у браузера убираю (микрофон оставляю: голосовой поиск)"
run cmd role add-role-holder --user 0 android.app.role.BROWSER com.phlox.tvwebbrowser >/dev/null 2>&1 || true
for pp in com.phlox.tvwebbrowser:CAMERA com.phlox.tvwebbrowser:ACCESS_COARSE_LOCATION \
          com.phlox.tvwebbrowser:ACCESS_FINE_LOCATION; do   # no RECORD_AUDIO revokes: VLC and AniLiberty search by voice
  run pm revoke "${pp%%:*}" "android.permission.${pp#*:}" >/dev/null 2>&1 || true
done

# ── LeanKeyboard as the default keyboard (Gboard stays installed as a fallback) ──
LEAN_IME=org.liskovsoft.androidtv.rukeyboard/com.liskovsoft.leankeyboard.ime.LeanbackImeService
run ime enable "$LEAN_IME" >/dev/null 2>&1 && run ime set "$LEAN_IME" >/dev/null 2>&1 || true

# ── disable clutter (pm disable-user: reversible, nothing is deleted) ────
say "Отключаю лишнее"
DISABLED_LOG="$(backup_dir)/disabled-by-cube.txt"
mkdir -p "$(dirname "$DISABLED_LOG")"
INSTALLED="$(ash pm list packages -e | sed 's/package://')"
HAVE_CUBE=0; grep -qx os.cube.launcher <<<"$INSTALLED" && HAVE_CUBE=1
# Never disabled, whatever debloat.txt says: voice, Play, GMS, Bluetooth/remote pairing, settings, OTA, vendor core.
NEVER='^(com\.google\.android\.(katniss|gms|gsf|tts|tv\.remote\.service|apps\.mediashell|tungsten\.setupwraith|webview|inputmethod\.latin)|com\.android\.(vending|bluetooth|systemui|settings|tv\.settings|providers\.(settings|media|tv|downloads|telephony)|phone|shell|webview)|com\.droidlogic\..*settings.*|com\.mft\.rcupair|com\.sdt\.(ota|upgrade|globalkey|vendor|frontpanel).*|os\.cube\.launcher|android)$'
while read -r pkg; do
  [[ -n "$pkg" ]] || continue
  if [[ "$pkg" =~ $NEVER ]]; then warn "$pkg в списке неприкасаемых — пропускаю"; continue; fi
  if [[ $HAVE_CUBE == 0 && "$pkg" == *launcher* ]]; then warn "лаунчер не установлен — $pkg не трогаю"; continue; fi
  if grep -qx "$pkg" <<<"$INSTALLED"; then
    echo "  − $pkg" >&2
    run pm disable-user --user 0 "$pkg" >/dev/null && [[ $DRY == 0 ]] && echo "$pkg" >>"$DISABLED_LOG"
  fi
done < <(grep -vE '^\s*(#|$)' "$HERE/debloat.txt" | awk '{print $1}')
sort -u -o "$DISABLED_LOG" "$DISABLED_LOG" 2>/dev/null || true

# ── system tweaks ────────────────────────────────────────────────────────
if [[ $DNS == 1 ]]; then
  say "Блокировка рекламы: AdGuard DNS (вернуть обычный DNS: adb shell settings put global private_dns_mode opportunistic)"
  run settings put global private_dns_mode hostname
  run settings put global private_dns_specifier dns.adguard-dns.com
fi
say "Анимации ×0.5, автовыключение через 4 ч без пульта, без лишнего сканирования"
run settings put global window_animation_scale 0.5
run settings put global transition_animation_scale 0.5
run settings put global animator_duration_scale 0.5
# Android asks «Вы ещё смотрите?» first; a key press keeps it on. Saves the lamp if someone falls asleep.
run settings put secure attentive_timeout 14400000
# weather uses IP location; nothing on a fixed projector needs GPS or background Wi-Fi scans
run settings put secure location_mode 0
run settings put global wifi_scan_always_enabled 0

if [[ $COMPILE == 1 ]]; then
  say "Компилирую большие приложения заранее (быстрее старт, меньше памяти). Ничего не запускай пару минут"
  for p in org.smarttube.stable ru.radiationx.anilibria.app.tv com.phlox.tvwebbrowser com.limelight de.benzac.msx; do
    grep -qx "$p" <<<"$INSTALLED" && { echo "  ⚙ $p" >&2; run cmd package compile -m speed-profile -f "$p" >/dev/null 2>&1 || true; }
  done
fi

# ── things only a person can do ──────────────────────────────────────────
grep -qx de.benzac.msx <<<"$INSTALLED" \
  || warn "Кино: установи Media Station X из Google Play (бесплатно), затем Settings → Start Parameter → t.llff.ws (запасной lift3.ws)"

say "Готово. Осталось руками на проекторе:"
cat >&2 <<'EOF'
  1. Перезагрузи проектор: отключённые системные службы освободят память только после перезагрузки.
  2. Нажми Home — откроется StonedTV_OS. Если система спросит лаунчер, выбери его → «Всегда».
  3. Кино: в Media Station X → Settings → Start Parameter → Setup → t.llff.ws; Validate Links → No.
  5. SmartTube: Настройки → SponsorBlock включить; «Привязать телефон», чтобы кастить с YouTube на телефоне.
  6. Google Play → Настройки → Автообновление приложений → выключить (меньше фоновой работы).
  7. Безопасность: ADB по сети открыт всей домашней Wi-Fi. Когда закончишь — Настройки → Для разработчиков →
     «Отладка по сети» выключить (включишь снова перед следующим обновлением), а старые доступы — «Отозвать».
EOF
