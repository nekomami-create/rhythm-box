package com.example.rhythmbox.web

import com.example.rhythmbox.core.OfflineRenderer
import org.khronos.webgl.Int16Array
import org.khronos.webgl.Int8Array
import org.khronos.webgl.set

/**
 * lamejs の npm パッケージ（1.2.1）は package.json の "main" が
 * ビルド前の未バンドルソース（src/js/index.js）を指しており、
 * require/webpack 経由で読み込むと未定義のグローバル参照
 * （MPEGMode 等）でそのまま壊れる。配布物に同梱されている
 * 正式なバンドル（lame.min.js）だけが単体で動く作りなので、
 * そちらを静的ファイルとして resources に置き、index.html で
 * <script> 読み込みしてグローバルの lamejs を使う
 * （npm 依存にはしない）。
 */
external object lamejs {
    class Mp3Encoder(channels: Int, sampleRate: Int, kbps: Int) {
        fun encodeBuffer(left: Int16Array, right: Int16Array): Int8Array
        fun flush(): Int8Array
    }
}

/** ステレオの MP3 を、描けた所から順に作っていく。 */
class Mp3Writer(sampleRate: Int, kbps: Int = 128) {
    private val encoder = lamejs.Mp3Encoder(2, sampleRate, kbps)
    private val chunks = mutableListOf<Int8Array>()

    /** [interleaved] は L/R 交互の PCM（-1.0..1.0）。 */
    fun write(interleaved: FloatArray) {
        val pcm = OfflineRenderer.toPcm16(interleaved)
        val left = Int16Array(pcm.size / 2)
        val right = Int16Array(pcm.size / 2)
        for (i in 0 until left.length) {
            left[i] = pcm[i * 2]
            right[i] = pcm[i * 2 + 1]
        }
        add(encoder.encodeBuffer(left, right))
    }

    /** 残りを書き切って、できた MP3 を断片の並びで返す。 */
    fun finish(): List<Int8Array> {
        add(encoder.flush())
        return chunks
    }

    private fun add(chunk: Int8Array) {
        if (chunk.length > 0) chunks += chunk
    }
}
