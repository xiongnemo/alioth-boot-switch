#!/bin/bash
# iOS Boot's APK from the Android SDK's own tools -- no Gradle: aapt2 (the manifest), javac, d8, zipalign, apksigner.
# Needs ANDROID_HOME (build-tools + a platform; GitHub's ubuntu runners have both) and a JDK.
# Signing: APK_KEYSTORE_B64 / APK_KEYSTORE_PASS (base64 of a PKCS12 keystore, alias "iosboot") when given -- updates
# then install over the old copy; otherwise a throwaway key (uninstall before installing a new build).
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?set ANDROID_HOME}}
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
PLAT=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)
VERSION=${VERSION:-0.1}
CODE=${CODE:-1}
echo "build-tools $(basename "$BT"), platform $(basename "$PLAT"), version $VERSION ($CODE)"
rm -rf out && mkdir -p out/classes out/dex
"$BT"/aapt2 link -o out/base.apk -I "$PLAT"/android.jar --manifest AndroidManifest.xml \
	--min-sdk-version 30 --target-sdk-version 34 --version-code "$CODE" --version-name "$VERSION"
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$PLAT"/android.jar -d out/classes \
	$(find src -name '*.java')
"$BT"/d8 --release --min-api 30 --lib "$PLAT"/android.jar --output out/dex $(find out/classes -name '*.class')
cp out/base.apk out/unsigned.apk
(cd out/dex && zip -q ../unsigned.apk classes.dex)
"$BT"/zipalign -f -p 4 out/unsigned.apk out/aligned.apk
if [ -n "${APK_KEYSTORE_B64:-}" ]; then
	echo "$APK_KEYSTORE_B64" | base64 -d > out/key.p12
	PASS=$APK_KEYSTORE_PASS
else
	echo "no APK_KEYSTORE_B64: a throwaway key"
	PASS=throwaway
	keytool -genkeypair -keystore out/key.p12 -storetype PKCS12 -storepass "$PASS" -alias iosboot -keyalg RSA \
		-keysize 2048 -validity 10000 -dname "CN=iOS Boot" > /dev/null
fi
"$BT"/apksigner sign --ks out/key.p12 --ks-key-alias iosboot --ks-pass "pass:$PASS" \
	--out "out/iosboot-$VERSION.apk" out/aligned.apk
rm -f out/key.p12
"$BT"/apksigner verify --print-certs "out/iosboot-$VERSION.apk" | head -2
ls -l out/*.apk
