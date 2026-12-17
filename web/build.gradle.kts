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
            "com/competitivewords/core/engine/TileBagTracker.kt",
            "com/competitivewords/core/engine/TileInspection.kt",
            "com/competitivewords/core/engine/RackSorter.kt",
            "com/competitivewords/core/ai/AiDifficulty.kt",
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
    into(layout.buildDirectory.dir("generated-web-lexicons/lexicons/bundled"))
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
        }
    }
}

tasks.named("wasmJsProcessResources") {
    dependsOn(syncWebLexicons)
}
