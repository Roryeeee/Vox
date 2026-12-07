package app.vox.core

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdpcmTest {
    @Test
    fun frameSizeIsFixed() {
        val frame = Adpcm.Encoder().encodeFrame(ShortArray(Adpcm.FRAME_SAMPLES))
        assertEquals(Adpcm.FRAME_BYTES, frame.size)
        assertNull(Adpcm.decodeFrame(ByteArray(10)))
    }

    @Test
    fun sineWaveSurvivesRoundTrip() {
        val enc = Adpcm.Encoder()
        var signal = 0.0
        var noise = 0.0
        for (f in 0 until 20) {
            val pcm = ShortArray(Adpcm.FRAME_SAMPLES) { i ->
                (8000 * sin(2 * PI * 440 * (f * Adpcm.FRAME_SAMPLES + i) / 8000.0)).toInt().toShort()
            }
            val out = Adpcm.decodeFrame(enc.encodeFrame(pcm))!!
            if (f >= 2) {
                for (i in pcm.indices) {
                    signal += pcm[i].toDouble() * pcm[i]
                    val d = (pcm[i] - out[i]).toDouble()
                    noise += d * d
                }
            }
        }
        val snr = 10 * log10(signal / noise)
        assertTrue("SNR was $snr dB", snr > 15)
    }
}
