#!/usr/bin/env bash
# Builds the "java" package: the compiler used by "shield build" and the classes that programs can use.
# Usage: build_java.sh <android.jar> <output folder> [jar]
#   Creates java.dex (gzip) and java.zip. "jar" creates code for the Java of a computer instead, for the tests.
set -euo pipefail
JAR="$1"; OUT="$2"; KIND="${3:-dex}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/packages/java"
BIN="${JAVA_HOME:+$JAVA_HOME/bin/}"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$OUT" "$ROOT/build"

get() {  # file, SHA-256, address
  if ! echo "$2  $ROOT/build/$1" | sha256sum -c --status &> /dev/null; then
    curl -fsSL --retry 12 --retry-all-errors --retry-delay 15 -o "$ROOT/build/$1" "$3"
    echo "$2  $ROOT/build/$1" | sha256sum -c
  fi
}
pack() { "${BIN}jar" --create --no-manifest --date=1990-01-01T00:00:00Z --file "$2" -C "$1" .; }  # folder, zip
# newer versions of ECJ use methods that Android 8 does not have
get ecj-3.26.0.jar ac0ba5876eaf7ebb47749a0d1be179c51f194b9dd0b875d1c09e1b530f5a2db5 https://repo1.maven.org/maven2/org/eclipse/jdt/ecj/3.26.0/ecj-3.26.0.jar
get r8-8.7.18.jar 58366f77067207c39a17d469de7b05701d2877212a9c55201bcb0af43e59e903 https://dl.google.com/android/maven2/com/android/tools/r8/8.7.18/r8-8.7.18.jar
ECJ="$ROOT/build/ecj-3.26.0.jar"; R8="$ROOT/build/r8-8.7.18.jar"

# what programs can use: the classes of Java, without the ones of Android, and shield.*
mkdir -p "$TMP/lib" "$TMP/stub/java/lang/invoke" "$TMP/main" "$TMP/res"
unzip -qo "$JAR" 'java/*' 'javax/crypto/*' 'org/json/*' -d "$TMP/lib"
cat > "$TMP/stub/java/lang/invoke/LambdaMetafactory.java" <<'J'
package java.lang.invoke;
public final class LambdaMetafactory {
    public static CallSite metafactory(MethodHandles.Lookup a, String b, MethodType c, MethodType d, MethodHandle e, MethodType f) throws Exception { return null; }
    public static CallSite altMetafactory(MethodHandles.Lookup a, String b, MethodType c, Object... d) throws Exception { return null; }
}
J
"${BIN}javac" -nowarn --patch-module "java.base=$TMP/stub" -d "$TMP/lib" "$TMP/stub/java/lang/invoke/LambdaMetafactory.java"
"${BIN}javac" -encoding UTF-8 --release 11 -nowarn -d "$TMP/lib" "$SRC"/lib/shield/*.java
pack "$TMP/lib" "$TMP/res/lib.zip"
cp "$SRC/src/errors.txt" "$TMP/res/"

"${BIN}javac" -encoding UTF-8 --release 11 -nowarn -cp "$ECJ:$R8" -d "$TMP/main" "$SRC"/src/*.java
pack "$TMP/main" "$TMP/main.jar"
if [ "$KIND" = jar ]; then
  unzip -qo "$ECJ" 'org/*' -d "$TMP/main"
  pack "$TMP/main" "$OUT/java.dex"
  unzip -qo "$ECJ" 'org/*' -x '*.class' -d "$TMP/res"
else
  cat > "$TMP/keep.pro" <<'K'
-keep class Compiler { public *; }
-dontobfuscate
-dontoptimize
-dontwarn **
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepclassmembers enum * { public static **[] values(); public static ** valueOf(java.lang.String); }
-keepclassmembers class org.eclipse.jdt.internal.compiler.problem.*, org.eclipse.jdt.internal.compiler.util.Messages { static <fields>; }
-keep class com.android.tools.r8.threading.** { *; }
K
  mkdir "$TMP/o"
  "${BIN}java" -cp "$R8" com.android.tools.r8.R8 --release --min-api 26 --lib "$JAR" --pg-conf "$TMP/keep.pro" --output "$TMP/o" "$TMP/main.jar" "$ECJ" "$R8" > "$TMP/log" 2>&1 || { tail -40 "$TMP/log"; exit 1; }
  if [ -e "$TMP/o/classes2.dex" ]; then echo "the compiler does not fit in one dex"; exit 1; fi
  gzip -9n < "$TMP/o/classes.dex" > "$OUT/java.dex"
  rm "$TMP/o/classes.dex"
  cp -r "$TMP/o/." "$TMP/res/"
  rm -rf "$TMP/res/resources/new_api_database.ser" "$TMP/res/META-INF" "$TMP/res/ecj.1"  # not used; see Dex.java
fi
pack "$TMP/res" "$OUT/java.zip"
echo "java: $(wc -c < "$OUT/java.dex") + $(wc -c < "$OUT/java.zip") bytes"
