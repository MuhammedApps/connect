#!/usr/bin/env bash
# Gradle'sız APK (arayüz: lite/, ağ çekirdeği ve servisler: app/ ile ortak).
#   sudo apt install openjdk-21-jdk aapt apksigner zipalign dalvik-exchange android-sdk-platform-23
#   Ayrıca Kotlin gerekir: KOTLINC (derleyici) ve KOTLIN_STDLIB (kotlin-stdlib.jar)
# İmza: KEYSTORE=/yol/anahtar.jks KS_PASS=... ./build.sh
set -euo pipefail
cd "$(dirname "$0")"
: "${KEYSTORE:?İmza anahtarının yolunu KEYSTORE ile verin}" "${KS_PASS:?KS_PASS gerekli}"
: "${KOTLIN_STDLIB:?kotlin-stdlib.jar yolunu KOTLIN_STDLIB ile verin}"
KOTLINC="${KOTLINC:-kotlinc}"
JAR="${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}"
src=app/src/main
pkg=$src/java/com/muhammedapps/connect
B=build/lite
rm -rf "$B"; mkdir -p "$B/gen" "$B/classes" "$B/res"

cp -r $src/res/. lite/res/. "$B/res/"
# targetSdk 33: eski android.jar "foregroundServiceType" özniteliğini tanımaz.
sed -e 's#<manifest xmlns:android="http://schemas.android.com/apk/res/android">#<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.muhammedapps.connect">\n    <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="33" />#' \
    -e '/android:foregroundServiceType=/s# */>#>#; /android:foregroundServiceType=/d' \
    "$src/AndroidManifest.xml" > "$B/AndroidManifest.xml"
# Silinen öznitelik satırı etiketi kapatıyordu; kendiliğinden kapanan etiketi geri koy.
sed -i 's#\(<service android:name=".ConnectService" android:exported="false"\)>\?$#\1 />#' "$B/AndroidManifest.xml"

# NOTIFICATIONS=0: bildirim erişimi bildirmeyen sürüm (bildirim/SMS/arama aktarımı yok).
if [ "${NOTIFICATIONS:-1}" = 0 ]; then
  sed -i '/<service android:name=".NotificationRelay"/,/<\/service>/d' "$B/AndroidManifest.xml"
fi

echo "==> Kaynaklar"
aapt package -f -m -J "$B/gen" -M "$B/AndroidManifest.xml" -S "$B/res" -I "$JAR" \
  --version-code 1 --version-name 0.1.0 -F "$B/unsigned.apk"
javac -source 8 -target 8 -Xlint:-options -bootclasspath "$JAR" -d "$B/classes" \
  $(find "$B/gen" -name R.java)

echo "==> Kotlin"
"$KOTLINC" $pkg/core/*.kt $pkg/Connect.kt $pkg/Compat.kt $pkg/ConnectService.kt $pkg/SystemHooks.kt \
  $pkg/Share.kt lite/java/*.kt -no-jdk -jvm-target 1.8 -Xlambdas=class -Xsam-conversions=class \
  -Xstring-concat=inline -cp "$JAR:$B/classes:$KOTLIN_STDLIB" -d "$B/classes"

echo "==> DEX"
cp "$KOTLIN_STDLIB" "$B/stdlib.jar"
zip -qd "$B/stdlib.jar" 'META-INF/versions/*' 'module-info.class' 2>/dev/null || true
dalvik-exchange --dex --min-sdk-version=26 --output="$B/classes.dex" "$B/classes" "$B/stdlib.jar"

echo "==> Paketleme ve imza"
(cd "$B" && aapt add unsigned.apk classes.dex >/dev/null)
zipalign -f 4 "$B/unsigned.apk" "$B/aligned.apk"
apksigner sign --ks "$KEYSTORE" --ks-pass env:KS_PASS --key-pass env:KS_PASS --ks-key-alias connect \
  --out "$B/Connect.apk" "$B/aligned.apk"
apksigner verify --verbose "$B/Connect.apk" | head -4
echo "==> Hazır: android/$B/Connect.apk"
