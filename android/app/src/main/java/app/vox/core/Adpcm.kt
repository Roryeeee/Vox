package app.vox.core

/** IMA ADPCM, 8 kHz mono, 240-sample frames. Frame = predictor(2) index(1) + 120 bytes. See protocol/SPEC.md §6. */
object Adpcm {
    const val FRAME_SAMPLES = 240
    const val FRAME_BYTES = 123
    const val FRAME_MS = 30

    private val STEPS = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80,
        88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598,
        658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327,
        3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289,
        16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
    )
    private val INDEX_ADJUST = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)

    private fun predict(pred: Int, step: Int, code: Int): Int {
        var diffq = step shr 3
        if ((code and 4) != 0) diffq += step
        if ((code and 2) != 0) diffq += step shr 1
        if ((code and 1) != 0) diffq += step shr 2
        val v = if ((code and 8) != 0) pred - diffq else pred + diffq
        return v.coerceIn(-32768, 32767)
    }

    private fun nextIndex(index: Int, code: Int): Int = (index + INDEX_ADJUST[code and 7]).coerceIn(0, 88)

    class Encoder {
        private var pred = 0
        private var index = 0

        fun encodeFrame(pcm: ShortArray): ByteArray {
            require(pcm.size == FRAME_SAMPLES) { "need $FRAME_SAMPLES samples" }
            val out = ByteArray(FRAME_BYTES)
            out[0] = (pred shr 8).toByte()
            out[1] = pred.toByte()
            out[2] = index.toByte()
            var i = 0
            while (i < FRAME_SAMPLES) {
                val lo = encodeSample(pcm[i].toInt())
                val hi = encodeSample(pcm[i + 1].toInt())
                out[3 + i / 2] = (lo or (hi shl 4)).toByte()
                i += 2
            }
            return out
        }

        private fun encodeSample(sample: Int): Int {
            val step = STEPS[index]
            var diff = sample - pred
            var code = 0
            if (diff < 0) {
                code = 8
                diff = -diff
            }
            var temp = step
            if (diff >= temp) {
                code = code or 4
                diff -= temp
            }
            temp = temp shr 1
            if (diff >= temp) {
                code = code or 2
                diff -= temp
            }
            temp = temp shr 1
            if (diff >= temp) code = code or 1
            pred = predict(pred, step, code)
            index = nextIndex(index, code)
            return code
        }
    }

    fun decodeFrame(frame: ByteArray): ShortArray? {
        if (frame.size != FRAME_BYTES) return null
        var pred = ((frame[0].toInt() shl 8) or (frame[1].toInt() and 0xFF)).toShort().toInt()
        var index = (frame[2].toInt() and 0xFF).coerceIn(0, 88)
        val out = ShortArray(FRAME_SAMPLES)
        for (i in 0 until FRAME_SAMPLES) {
            val b = frame[3 + i / 2].toInt() and 0xFF
            val code = if (i % 2 == 0) b and 0x0F else b shr 4
            pred = predict(pred, STEPS[index], code)
            index = nextIndex(index, code)
            out[i] = pred.toShort()
        }
        return out
    }
}
