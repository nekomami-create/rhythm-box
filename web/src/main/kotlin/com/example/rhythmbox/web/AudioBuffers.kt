package com.example.rhythmbox.web

import org.khronos.webgl.Float32Array
import org.khronos.webgl.set

/**
 * Kotlin で計算した波形を、ネイティブの AudioBuffer に詰める。
 *
 * [channels] は [samples] の並び方。合成した音（コード・ベース・リード）は
 * L/R 交互の 2、ドラムの波形（[com.example.rhythmbox.core.DrumSynth]）は
 * モノラルの 1。取り違えると 1 オクターブ高く、長さが半分になって鳴る。
 */
internal fun toAudioBuffer(ctx: dynamic, samples: FloatArray, sampleRate: Int, channels: Int): dynamic {
    val frames = samples.size / channels
    val buffer = ctx.createBuffer(channels, frames, sampleRate)
    for (channel in 0 until channels) {
        val data = Float32Array(frames)
        for (i in 0 until frames) data[i] = samples[i * channels + channel]
        buffer.copyToChannel(data, channel)
    }
    return buffer
}
