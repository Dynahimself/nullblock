#!/usr/bin/env bash
set -euo pipefail

root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
stage=/home/dyna/.cache/nullblock-build
cd "$root"
mkdir -p /home/dyna/hermes-projects/nullblock/build
exec 9>/home/dyna/hermes-projects/nullblock/build/laptop.lock
flock 9
if (( $# == 0 )); then set -- testDebugUnitTest assembleDebug assembleRelease; fi
rsync -az --delete --exclude=.git --exclude=build --exclude=app/build \
    --exclude=.gradle --exclude=.kotlin --exclude=local.properties --exclude='*.jks' \
    --exclude='*.keystore' --exclude=keystore.properties ./ "laptop:$stage/"

# Preserve argument boundaries across the remote login shell.
printf -v tasks ' %q' "$@"
result=0
ssh laptop "bash -s --$tasks" <<'REMOTE' || result=$?
set -euo pipefail
cd /home/dyna/.cache/nullblock-build
export ANDROID_HOME=/home/dyna/Android/Sdk
JAVA_HOME=/nix/store/74icc1j3bvsjqs51mih1qh9gafawpdq2-openjdk-21.0.13.0.2+1
if [[ ! -x "$JAVA_HOME/bin/java" ]]; then
    JAVA_HOME=
    for candidate in /nix/store/*openjdk-21*/bin/java; do
        if [[ -x "$candidate" ]]; then
            JAVA_HOME=${candidate%/bin/java}
            break
        fi
    done
    if [[ -z "$JAVA_HOME" ]]; then
        java_bin=$(command -v java)
        java_bin=$(readlink -f "$java_bin")
        JAVA_HOME=$(dirname "$(dirname "$java_bin")")
    fi
fi
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"
gradle=/home/dyna/.gradle/wrapper/dists/gradle-9.5.0-bin/bvnork1r7n8i6kp5cnkibsc9q/gradle-9.5.0/bin/gradle
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
umask 077
config=/home/dyna/.config/nullblock
mkdir -p "$config"
store="$config/release.jks"
props="$config/keystore.properties"
if [[ ! -e "$store" && ! -e "$props" ]]; then
    # Only an encrypted, user-bound credential persists on disk.
    sealed=$(head -c 36 /dev/urandom | base64 | systemd-creds encrypt --user --name=nullblock - - | base64 -w0)
    printf 'storeFile=%s\nkeyAlias=nullblock\nsealedPassword=%s\n' "$store" "$sealed" > "$props.new"
    mv "$props.new" "$props"
fi
secret=$(sed -n 's/^sealedPassword=//p' "$props" | base64 -d | systemd-creds decrypt --user --name=nullblock - -)
[[ -n "$secret" ]] || exit 1
export NULLBLOCK_SIGNING_SECRET="$secret"
if [[ ! -e "$store" ]]; then
    keytool -genkeypair -alias nullblock -keyalg RSA -keysize 2048 -validity 10000 \
        -keystore "$store" -storetype PKCS12 -storepass:env NULLBLOCK_SIGNING_SECRET \
        -dname "CN=NullBlock, O=Dyna" -noprompt
fi
chmod 600 "$store" "$props"
nice -n 10 ionice -c 3 "$gradle" --max-workers=4 --no-daemon \
    -Dorg.gradle.jvmargs="-Xmx2560m -XX:MaxMetaspaceSize=512m" "$@"
apk=app/build/outputs/apk/release/app-release.apk
for task in "$@"; do
    case "${task##*:}" in
        assembleDebug) test -s app/build/outputs/apk/debug/app-debug.apk ;;
        assembleRelease|assemble|build|packageRelease)
            test -s "$apk"
            test -s app/build/outputs/mapping/release/mapping.txt
            sdk="$ANDROID_HOME/build-tools/36.0.0"
            java -jar "$sdk/lib/apksigner.jar" verify --verbose "$apk"
            "$sdk/aapt2" dump badging "$apk" |
                grep -E '^(package:|minSdkVersion:|targetSdkVersion:|application:|launchable-activity:)'
            "$sdk/dexdump" "$apk" | awk '
                /^Opened / { print }
                /Class descriptor.*Ldev\/dyna\/nullblock\/MainActivity;/ { activity = 1; print }
                /Class descriptor.*Ldev\/dyna\/nullblock\/NullBlockApp;/ { app = 1; print }
                END { exit !(activity && app) }'
            apk_entries="$(unzip -l "$apk")"
            for abi in arm64-v8a x86_64 x86; do
                grep -q "lib/$abi/" <<<"$apk_entries" || { echo "Missing ABI $abi in $apk" >&2; exit 1; }
            done
            stat -c 'Signed APK: %s bytes' "$apk"
            ;;
    esac
done
REMOTE

# Collect diagnostics even after failures. Only build outputs ever travel back.
mkdir -p app/build
if ssh laptop "test -d $stage/app/build"; then
    rsync -az --delete --include='/compose_compiler/***' --include='/reports/***' --include='/test-results/***' \
        --include='/screenshots*/***' --include='/outputs/' --include='/outputs/apk/***' --include='/outputs/mapping/***' \
        --exclude='*' "laptop:$stage/app/build/" app/build/
fi
exit "$result"
