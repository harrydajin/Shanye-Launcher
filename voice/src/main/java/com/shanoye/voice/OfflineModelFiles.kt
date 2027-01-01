package com.shanoye.voice

import java.io.File

/** Exact uncompressed lengths in the SHA-256 pinned archives.
 * Vosk ships an empty online_cmvn.conf. It must exist even though it has zero bytes.
 */
internal object OfflineModelFiles {
    val sherpa = mapOf(
        "encoder.int8.onnx" to 161141793L,
        "decoder.onnx" to 5165083L,
        "joiner.int8.onnx" to 1033416L,
        "tokens.txt" to 20628L,
    )

    val vosk = mapOf(
        "README" to 82L,
        "am/final.mdl" to 15901896L,
        "conf/mfcc.conf" to 153L,
        "conf/model.conf" to 289L,
        "graph/disambig_tid.int" to 234L,
        "graph/Gr.fst" to 26082259L,
        "graph/HCLr.fst" to 16158762L,
        "graph/phones/word_boundary.int" to 7161L,
        "ivector/final.dubm" to 168048L,
        "ivector/final.ie" to 9927287L,
        "ivector/final.mat" to 44975L,
        "ivector/global_cmvn.stats" to 1090L,
        "ivector/online_cmvn.conf" to 0L,
        "ivector/splice.conf" to 35L,
    )

    // Only written in a private staging directory after signature, ZIP hash and lengths all match.
    private const val MARK = ".shanye-model"
    fun mark(dir: File, release: SpeechModelRelease) {
        File(dir, MARK).writeText(release.revision.toString() + "," +
            release.lengths.toSortedMap().values.joinToString(","))
    }

    fun revision(dir: File, baseline: Map<String, Long>): Int {
        val marker = File(dir, MARK)
        if (!marker.exists()) return if (complete(dir, baseline)) 1 else 0
        return runCatching {
            val values = marker.readText().split(',')
            require(values.size == baseline.size + 1)
            val lengths = baseline.keys.sorted().zip(values.drop(1).map(String::toLong)).toMap()
            if (complete(dir, lengths)) values.first().toInt().coerceAtLeast(0) else 0
        }.getOrDefault(0)
    }

    fun complete(dir: File, files: Map<String, Long>): Boolean =
        files.all { (path, bytes) -> File(dir, path).let { it.isFile && it.length() == bytes } }
}
