plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// FM 音源と弦の音を、ブラウザの音声処理係（AudioWorklet）で動かすための小さな束。
//
// 音声処理係は画面とは別の場所で動き、window も Tone.js も無いので、:web の束は
// 読み込めない。音の計算は core の FmVoice と StringVoice をそのまま使うので、書き出した MP3 や
// Android 版と同じ音になる。できたファイルは :web が取り込む。
kotlin {
    js(IR) {
        browser {
            commonWebpackConfig {
                outputFileName = "fm-voices.js"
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
        }
    }
}
