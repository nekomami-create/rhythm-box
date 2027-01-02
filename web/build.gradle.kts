import org.apache.tools.ant.filters.ReplaceTokens

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// core と同じ音楽ロジックを、Android に依存しない形でそのまま使う。
// core/build.gradle.kts は変えていないので :app の依存解決には影響しない。
//
// js のみの1ターゲットだが、kotlin("js")（単一ターゲット）ではなく
// multiplatform + js() にしてある。core 側の kotlin.concurrent.Volatile
// （@OptionalExpectation）は commonMain 経由でないと解決できないため
// （kotlin("js") の main は「共通ソース」として扱われない）。
kotlin {
    js(IR) {
        browser {
            commonWebpackConfig {
                outputFileName = "breakbox-web.js"
            }
        }
        binaries.executable()
    }
    sourceSets {
        val commonMain by getting {
            kotlin.srcDir("../core/src/main/kotlin")
            dependencies {
                implementation(libs.kotlinx.serialization.json)
            }
        }
        val jsMain by getting {
            kotlin.srcDir("src/main/kotlin")
            resources.srcDir("src/main/resources")
            dependencies {
                // 鑑賞モードのリアルタイム再生のスケジューラとして使う
                // （音の合成は引き続き core/Kotlin 側。Tone.js には正確な
                // タイミングで鳴らす役目だけを任せる）。MIT ライセンス。
                implementation(npm("tone", "15.0.4"))
            }
        }
    }
}

// FM 音源を動かす束（:web-fm）も、同じ場所に置いて配る。
evaluationDependsOn(":web-fm")

tasks.named<Copy>("jsProcessResources") {
    // ホームに出すバージョン。公開するときに、web.yml が日時を渡す。
    // スクリプトの変数や関数を filter に渡すと、設定キャッシュに入れられず失敗する。
    val version = providers.environmentVariable("APP_VERSION").orElse("開発版").get()
    inputs.property("appVersion", version)
    filteringCharset = "UTF-8"
    filesMatching(listOf("index.html", "version.txt")) { filter<ReplaceTokens>("tokens" to mapOf("version" to version)) }
    from(project(":web-fm").tasks.named("jsBrowserDistribution")) {
        include("fm-voices.js", "fm-processor.js")
    }
}
