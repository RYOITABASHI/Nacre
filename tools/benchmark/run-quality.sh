#!/usr/bin/env bash
# Run the dictionary quality suites on a plain JVM using the checkout's assets.
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.."
root=$PWD
tool_dir=${NACRE_BENCH_TOOLS:-"$HOME/workspace/tools"}
jdk="$tool_dir/jdk-17/bin"
libs="$tool_dir/bench-libs"
android="$tool_dir/android-sdk/platforms/android-36/android.jar"
protoc="$tool_dir/protoc/bin/protoc"
package=space.manus.nacre.ime.input
package_path=${package//./\/}
main="ime-core/src/main/kotlin/$package_path"
tests="ime-core/src/test/kotlin/$package_path"
ai="ime-ai/src/main/kotlin/space/manus/nacre/ai"

suites=(ConversionBenchmarkTest CompletionBenchmarkTest QualityHeldoutBenchmarkTest)
if (($#)); then
  if [[ $# == 1 && $1 == --legacy ]]; then
    suites=(ConversionBenchmarkTest CompletionBenchmarkTest)
  else
    echo "Usage: $0 [--legacy]" >&2
    exit 2
  fi
fi

# Dictionary loading tolerates missing optional assets. Fail early if this
# benchmark would silently measure without one of its required inputs.
for path in ime-core/src/main/assets/dict/{mozc_dict.bin,connection.bin,collocations.tsv.gz,phrase_frequencies.tsv.gz} \
    "$android" "$jdk/java" "$jdk/javac" "$protoc" \
    "$libs"/{annotations-13.0,junit-4.13.2,hamcrest-core-1.3,kotlin-stdlib-2.1.0,protobuf-javalite-3.25.5,kotlin-compiler-embeddable-2.1.0,kotlinx-coroutines-core-jvm-1.9.0,trove4j-1.0.20200330}.jar; do
  if [[ ! -s $path ]]; then
    echo "Missing benchmark input: $path" >&2
    exit 1
  fi
done

scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
mkdir -p "$scratch"/{classes,generated,ime-core/src/main,tools}
ln -s "$root/ime-core/src/main/assets" "$scratch/ime-core/src/main/assets"
ln -s "$root/tools/benchmark" "$scratch/tools/benchmark"
cat > "$scratch/Log.java" <<'JAVA'
package android.util;

public final class Log {
    public static int i(String tag, String message) { return 0; }
    public static int w(String tag, String message) { return 0; }
    public static int w(String tag, String message, Throwable error) { return 0; }
    public static int e(String tag, String message) { return 0; }
    public static int e(String tag, String message, Throwable error) { return 0; }
}
JAVA

classpath="$scratch/classes:$android"
for jar in "$libs"/{annotations-13.0,junit-4.13.2,hamcrest-core-1.3,kotlin-stdlib-2.1.0,protobuf-javalite-3.25.5}.jar; do
  classpath="$classpath:$jar"
done
"$protoc" -I ime-core/src/main/proto --java_out=lite:"$scratch/generated" \
  ime-core/src/main/proto/protocol/*.proto
mapfile -t generated < <(find "$scratch/generated" -name '*.java' -print)
"$jdk/javac" -encoding UTF-8 -cp "$classpath" -d "$scratch/classes" "$scratch/Log.java" \
  "${generated[@]}" ime-core/src/main/java/com/google/android/apps/inputmethod/libs/mozc/session/MozcJNI.java

# The dictionary interfaces live at the end of InputEngine.kt. Compile
# those declarations verbatim without pulling in the Android UI.
awk 'NR == 1 || /^data class ConversionCandidate\(/ { print; if (NR != 1) api = 1; next }
     api { print } END { if (!api) exit 1 }' "$main/InputEngine.kt" > "$scratch/DictionaryApi.kt"
sources=()
for suite in "${suites[@]}"; do
  sources+=("$tests/$suite.kt")
done
"$jdk/java" -Xmx650m -cp "$libs/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 17 -classpath "$classpath" -d "$scratch/classes" \
  "$scratch/DictionaryApi.kt" \
  "$main"/{NacreDictionary,NacreMozcEngine,Collocations,ConversionLearning,PhraseFrequencies,DictionaryDataSource,NumberReading,SwipeDecoder,ShellyBridgeContext,JapaneseEngine}.kt \
  "$ai"/{KenLmScorer,KenLmJni}.kt "${sources[@]}"

echo "Source HEAD: $(git rev-parse HEAD)"
sha256sum ime-core/src/main/assets/dict/* tools/benchmark/{sentences,phrases_heldout,completions,completions_heldout,quality_authored,quality_names}.tsv
cd "$scratch"
unset NACRE_PHRASE_TABLE
for suite in "${suites[@]}"; do
  "$jdk/java" "-Xmx${NACRE_BENCH_HEAP:-1800m}" -XX:+UseSerialGC \
    -Duser.language=en -Duser.country=US -Dfile.encoding=UTF-8 \
    -cp "$classpath" org.junit.runner.JUnitCore "$package.$suite"
done
