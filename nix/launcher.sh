#!/usr/bin/env bash
set -euo pipefail

APK_PATH="@apkPath@"
VERSION="@version@"
APP_ID="dev.dyna.nullblock"

notify() {
    notify-send -a "NullBlock" -i nullblock "$@" 2>/dev/null || true
}

session_running() {
    local status
    status="$(waydroid status 2>/dev/null || true)"
    grep -Eq '^Session:[[:space:]]+RUNNING$' <<<"$status"
}

install_only=0
case "${1:-}" in
    "") ;;
    --install-only) install_only=1 ;;
    --stop) exec waydroid session stop ;;
    --version)
        printf '%s\n' "$VERSION"
        exit 0
        ;;
    -h|--help)
        printf 'Usage: nullblock [--install-only | --stop | --version]\n'
        exit 0
        ;;
    *)
        printf 'Unknown option: %s\n' "$1" >&2
        exit 2
        ;;
esac

# Step 1: Ensure Waydroid is initialized.
if [[ ! -f /var/lib/waydroid/waydroid.cfg ]]; then
    notify "NullBlock requires one-time Waydroid setup" "Run in a terminal: sudo waydroid init"
    printf 'NullBlock requires one-time Waydroid setup. Run: sudo waydroid init\n' >&2
    exit 1
fi

# Step 2: Ensure Waydroid container and session are running invisibly.
if ! session_running; then
    if ! systemctl is-active --quiet waydroid-container.service; then
        notify "NullBlock" "Waydroid container service is stopped"
        printf 'Waydroid container service is stopped (waydroid-container.service)\n' >&2
        exit 1
    fi

    notify -t 2500 "NullBlock" "Starting app runtime…"
    nohup waydroid session start >/dev/null 2>&1 </dev/null &

    ready=0
    for _ in $(seq 1 90); do
        if session_running && waydroid app list >/dev/null 2>&1; then
            ready=1
            break
        fi
        sleep 0.5
    done
    if (( ! ready )); then
        notify "NullBlock" "Timed out waiting for app runtime"
        printf 'Timed out waiting for Waydroid session and package manager\n' >&2
        exit 1
    fi
fi

# Step 3: Enforce seamless multi-window mode.
if [[ "$(waydroid prop get persist.waydroid.multi_windows 2>/dev/null || true)" != "true" ]]; then
    waydroid prop set persist.waydroid.multi_windows true >/dev/null
fi

# Step 4: Idempotent APK install / in-place upgrade.
data_dir="${XDG_DATA_HOME:-$HOME/.local/share}/nullblock"
stamp="$data_dir/installed-apk"
current_stamp=""
if [[ -f "$stamp" ]]; then
    current_stamp="$(<"$stamp")"
fi

pkg_installed=0
app_list="$(waydroid app list 2>/dev/null || true)"
if grep -Fq "packageName: ${APP_ID}" <<<"$app_list"; then
    pkg_installed=1
fi

if (( ! pkg_installed )) || [[ "$current_stamp" != "$APK_PATH" ]]; then
    notify -t 2500 "NullBlock" "Updating to v${VERSION}…"
    waydroid app install "$APK_PATH"
    mkdir -p "$data_dir"
    printf '%s\n' "$APK_PATH" > "$stamp"
fi

# Suppress duplicate Waydroid desktop entry so Rofi only shows one NullBlock icon.
dup_desktop="${XDG_DATA_HOME:-$HOME/.local/share}/applications/waydroid.${APP_ID}.desktop"
if [[ -f "$dup_desktop" ]]; then
    if grep -q '^NoDisplay=' "$dup_desktop"; then
        sed -i 's/^NoDisplay=.*/NoDisplay=true/' "$dup_desktop"
    elif grep -q '^\[Desktop Entry\]' "$dup_desktop"; then
        sed -i '/^\[Desktop Entry\]/a NoDisplay=true' "$dup_desktop"
    else
        printf '\nNoDisplay=true\n' >> "$dup_desktop"
    fi
fi

# Step 5: Launch unless --install-only was requested.
if (( install_only )); then
    exit 0
fi

exec waydroid app launch "$APP_ID"
