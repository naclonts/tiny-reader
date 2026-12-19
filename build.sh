#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_JAR:=$ANDROID_HOME/platforms/android-35/android.jar}"
if [[ -n "${ANDROID_HOME:-}" ]]; then export PATH="$ANDROID_HOME/build-tools/35.0.0:$PATH"; fi
python3 prepare.py "$@"
if [[ " $* " == *" --test "* ]]; then
    mkdir -p build/test
    javac -encoding UTF-8 -cp 'build/cache/*' -d build/test src/{Speech,Kitten,Phrases,LiveAudio,Pronunciation,Latin,WaveformPeaks,Clean,Numbers,Library,Failure,Pending,Playback}.java test/*.java
    java -cp 'build/test:build/cache/*' app.tinyreader.Cleanup
    java -cp "build/test:build/cache/*" app.tinyreader.PronunciationTest
    java -cp "build/test:build/cache/*" app.tinyreader.LatinTest
    java -cp "build/test:build/cache/*" app.tinyreader.WaveformTest
    java -cp "build/test:build/cache/*" app.tinyreader.PhrasesTest
    java -cp "build/test:build/cache/*" app.tinyreader.LiveAudioTest
    java -cp "build/test:build/cache/*" app.tinyreader.Recording
    java -cp 'build/test:build/cache/*' app.tinyreader.Smoke
    java -cp "build/test:build/cache/*" app.tinyreader.LibraryTest
    java -cp "build/test:build/cache/*" app.tinyreader.ResumeTest
    java -cp "build/test:build/cache/*" app.tinyreader.PlaybackTest
fi
cp -r notices build/assets/
cd build
out=$(mktemp -d "$PWD/apk.XXXXXX")
mkdir -p "$out/classes" "$out/dex" "$out/lib"
cp -r ort/jni/{arm64-v8a,x86_64} "$out/lib/"
aapt2 compile --dir ../res -o "$out/res.zip"
aapt2 link -0 onnx -I "$ANDROID_JAR" -A assets -A pdf/assets --manifest ../AndroidManifest.xml -o "$out/base.apk" "$out/res.zip"
javac -encoding UTF-8 --release 8 -cp "$ANDROID_JAR:ort/classes.jar:pdf/classes.jar:cache/jsoup.jar" -d "$out/classes" ../src/*.java
jar cf "$out/app.jar" -C "$out/classes" .
d8 --min-api 26 --lib "$ANDROID_JAR" --output "$out/dex" "$out/app.jar" ort/classes.jar pdf/classes.jar cache/jsoup.jar
(cd "$out"; zip -q -r base.apk lib; zip -q -j base.apk dex/*.dex)
zipalign -f -P 16 4 "$out/base.apk" "$out/aligned.apk"
if [[ " $* " == *" --unsigned "* ]]; then
    cp "$out/aligned.apk" unsigned.apk
    exit 0
fi
if [[ ${GITHUB_REF:-} == refs/tags/v* ]]; then
    echo 'Refusing to sign a version tag with a debug key' >&2
    exit 1
fi
if [[ ! -f debug.jks ]]; then
    keytool -genkeypair -keystore debug.jks -alias tiny -keyalg RSA -keysize 2048 -validity 10000 -storepass android -keypass android -dname "CN=Tiny Reader Debug"
fi
apksigner sign --ks debug.jks --ks-pass pass:android --out TinyReader.apk "$out/aligned.apk"
apksigner verify --verbose TinyReader.apk
