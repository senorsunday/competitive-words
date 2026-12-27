import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val syncCoreEngineSources = tasks.register<Sync>("syncCoreEngineSources") {
    from(rootProject.file("core/src/main/kotlin")) {
        include(
            "com/competitivewords/core/model/DomainModels.kt",
            "com/competitivewords/core/board/BoardGeometry.kt",
            "com/competitivewords/core/board/BonusLayoutGenerator.kt",
            "com/competitivewords/core/tiles/LanguageRegistry.kt",
            "com/competitivewords/core/lexicon/LexiconCore.kt",
            "com/competitivewords/core/engine/MatchEngine.kt",
            "com/competitivewords/core/engine/ShiftyBoardEngine.kt",
            "com/competitivewords/core/engine/RulesetPresets.kt",
            "com/competitivewords/core/engine/GameCatalog.kt",
            "com/competitivewords/core/ui/BoardPaletteTokens.kt",
            "com/competitivewords/core/engine/TileBagTracker.kt",
            "com/competitivewords/core/engine/TileInspection.kt",
            "com/competitivewords/core/engine/RackSorter.kt",
            "com/competitivewords/core/engine/MatchShareCardFormatter.kt",
            "com/competitivewords/core/engine/MatchReplay.kt",
            "com/competitivewords/core/engine/MatchStandings.kt",
            "com/competitivewords/core/engine/AchievementEngine.kt",
            "com/competitivewords/core/engine/ItemCatalog.kt",
            "com/competitivewords/core/engine/ScoreBreakdown.kt",
            "com/competitivewords/core/engine/ItemModeEngine.kt",
            "com/competitivewords/core/engine/DuplicateMatchEngine.kt",
            "com/competitivewords/core/engine/FreeForAllEngine.kt",
            "com/competitivewords/core/engine/GrowingBoardEngine.kt",
            "com/competitivewords/core/engine/SpecialModesEngine.kt",
            "com/competitivewords/core/engine/ThemeModeEngine.kt",
            "com/competitivewords/core/engine/ClearBagSolitaireEngine.kt",
            "com/competitivewords/core/engine/SpeedBlitzEngine.kt",
            "com/competitivewords/core/engine/DailyChallengeGenerator.kt",
            "com/competitivewords/core/engine/DailyPuzzleEngine.kt",
            "com/competitivewords/core/engine/DailyBoardClearEngine.kt",
            "com/competitivewords/core/engine/DailyBridgeEngine.kt",
            "com/competitivewords/core/engine/GridlockEngine.kt",
            "com/competitivewords/core/engine/RackPracticeEngine.kt",
            "com/competitivewords/core/ai/AiDifficulty.kt",
            "com/competitivewords/core/ai/AiDecisionTape.kt",
            "com/competitivewords/core/ai/AiPlayerEngine.kt",
            "com/competitivewords/core/ai/BoardDefense.kt",
            "com/competitivewords/core/ai/RackLeaveEvaluator.kt",
            "com/competitivewords/core/ai/AiCommentaryEngine.kt",
            "com/competitivewords/core/ai/AiCommentaryLocalizations.kt",
            "com/competitivewords/core/ai/MatchCoach.kt"
        )
    }
    into(layout.buildDirectory.dir("generated-core-sources"))
}

val syncWebLexicons = tasks.register<Sync>("syncWebLexicons") {
    from(rootProject.file("app/src/main/assets/lexicons")) {
        include("*.lex")
    }
    // The licenses of the word lists ask for their notices to travel with them.
    from(rootProject.file("app/src/main/assets/licenses")) {
        include("WORD-LISTS.txt", "SCOWL-COPYRIGHT.txt", "APACHE-2.0.txt")
    }
    into(layout.buildDirectory.dir("generated-web-lexicons/lexicons/bundled"))
}

val syncWebFonts = tasks.register<Sync>("syncWebFonts") {
    from(rootProject.file("app/src/main/res/font")) {
        include("*.ttf")
    }
    into(layout.buildDirectory.dir("generated-web-fonts/fonts"))
}

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("competitive-words-wasm")
        browser {
            commonWebpackConfig {
                outputFileName = "competitive-words-wasm.js"
            }
            testTask {
                enabled = false
            }
        }
        binaries.executable()
    }

    sourceSets {
        named("wasmJsMain") {
            kotlin.srcDir(syncCoreEngineSources.map { it.destinationDir })
            resources.srcDir(layout.buildDirectory.dir("generated-web-lexicons"))
            resources.srcDir(layout.buildDirectory.dir("generated-web-fonts"))
        }
    }
}

tasks.named("wasmJsProcessResources") {
    dependsOn(syncWebLexicons, syncWebFonts)
}
