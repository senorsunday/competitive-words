#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
GRADLE_LIB="/usr/share/gradle/lib"
OUT_DIR="$ROOT_DIR/out/core-offline-test"
rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR/main" "$OUT_DIR/test"

KOTLIN_COMPILER="$GRADLE_LIB/kotlin-compiler-embeddable-1.9.22.jar"
KOTLIN_STDLIB="$GRADLE_LIB/kotlin-stdlib-1.9.22.jar"
JUNIT_JAR="$GRADLE_LIB/junit-4.13.2.jar"
HAMCREST_JAR="$GRADLE_LIB/hamcrest-core-1.3.jar"
# :core compiles against zstd-jni (core/build.gradle.kts); point ZSTD_JAR at a local copy of that jar.
# Only the binary artifact: skip -sources/-javadoc jars, and tolerate a missing search directory.
ZSTD_JAR="${ZSTD_JAR:-$({ find "$HOME/.gradle" "$GRADLE_LIB" -name 'zstd-jni-*.jar' \
    ! -name '*-sources.jar' ! -name '*-javadoc.jar' 2>/dev/null || true; } | head -n 1)}"
if [[ -z "$ZSTD_JAR" || ! -f "$ZSTD_JAR" ]]; then
    echo "zstd-jni jar not found; set ZSTD_JAR to its path." >&2
    exit 1
fi

COMPILER_CP="$GRADLE_LIB/*"

echo "==> Compiling :core main Kotlin sources..."
mapfile -t MAIN_FILES < <(find "$ROOT_DIR/core/src/main/kotlin" -name '*.kt' | sort)
java -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib \
    -jvm-target 17 \
    -classpath "$KOTLIN_STDLIB:$ZSTD_JAR" \
    -d "$OUT_DIR/main" \
    "${MAIN_FILES[@]}"

echo "==> Compiling :core test Kotlin sources..."
mapfile -t TEST_FILES < <(find "$ROOT_DIR/core/src/test/kotlin" -name '*.kt' | sort)
java -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib \
    -jvm-target 17 \
    -Xfriend-paths="$OUT_DIR/main" \
    -classpath "$KOTLIN_STDLIB:$ZSTD_JAR:$JUNIT_JAR:$HAMCREST_JAR:$OUT_DIR/main" \
    -d "$OUT_DIR/test" \
    "${TEST_FILES[@]}"

echo "==> Running JUnit 4 suite..."
java -cp "$KOTLIN_STDLIB:$ZSTD_JAR:$JUNIT_JAR:$HAMCREST_JAR:$OUT_DIR/main:$OUT_DIR/test" \
    org.junit.runner.JUnitCore \
    com.competitivewords.core.BoardAndBonusTest \
    com.competitivewords.core.LanguageAndLexiconTest \
    com.competitivewords.core.MentalPokerAndIdentityTest \
    com.competitivewords.core.MatchEngineTest \
    com.competitivewords.core.AiPlayerTest \
    com.competitivewords.core.TileInspectionAndCommentaryTest \
    com.competitivewords.core.P2pMatchSessionEndToEndTest \
    com.competitivewords.core.QrCodeAndBagTrackerTest \
    com.competitivewords.core.ReplayAndRulesetCodecTest \
    com.competitivewords.core.ChallengeAndDailyTest \
    com.competitivewords.core.AchievementEngineTest \
    com.competitivewords.core.AnalyticsAndPracticeTest \
    com.competitivewords.core.ShareDuplicateLadderTest \
    com.competitivewords.core.ReplayPresetWordBankTest
