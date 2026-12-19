#!/bin/bash
# Optional Android lifecycle tests. Run after build.sh with JDK 17 and Maven.
set -euo pipefail
cd "$(dirname "$0")/../.."
root=$PWD
out="$root/build/lifecycle"
mkdir -p "$out/classes"
cd "$out"
google=https://dl.google.com/dl/android/maven2/androidx/test
central=https://repo.maven.apache.org/maven2/org/robolectric/android-all
for version in 14-robolectric-10818077 15-robolectric-12650502; do
    jar="android-all-$version.jar"
    [[ -f "$jar" ]] || curl -fSL "$central/$version/$jar" -o "$jar"
done
[[ -f monitor.aar ]] || curl -fSL "$google/monitor/1.7.2/monitor-1.7.2.aar" -o monitor.aar
[[ -f espresso.aar ]] || curl -fSL "$google/espresso/espresso-idling-resource/3.6.1/espresso-idling-resource-3.6.1.aar" -o espresso.aar
sha256sum -c "$root/test/android/checksums"
unzip -p monitor.aar classes.jar >monitor.jar
unzip -p espresso.aar classes.jar >espresso.jar
mvn -q -f "$root/test/android/pom.xml" org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath -Dmdep.outputFile="$out/cp"
cp="classes:$(cat cp):monitor.jar:espresso.jar:android-all-15-robolectric-12650502.jar:../ort/classes.jar:../pdf/classes.jar:../cache/jsoup.jar"
javac -encoding UTF-8 -cp "$cp" -d classes "$root"/src/*.java "$root"/test/android/*Test.java
java --add-opens=java.base/java.io=ALL-UNNAMED -Drobolectric.offline=true -Drobolectric.usePreinstrumentedJars=false -Drobolectric.dependency.dir="$out" \
    -cp "$cp" org.junit.runner.JUnitCore app.tinyreader.PlaybackServiceTest app.tinyreader.GenerationServiceTest app.tinyreader.LivePlayerTest app.tinyreader.ListeningTest app.tinyreader.UpdatesTest
