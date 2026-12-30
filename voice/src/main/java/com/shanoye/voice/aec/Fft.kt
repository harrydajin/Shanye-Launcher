package com.shanoye.voice.aec

/**
 * 定长 radix-2 复数 FFT。512 点、双精度，够 AEC 用，也不值得引第三方库。
 */
class Fft(private val n: Int) {

    private val rev = IntArray(n)
    private val wr = DoubleArray(n / 2)
    private val wi = DoubleArray(n / 2)

    init {
        require(n > 1 && Integer.bitCount(n) == 1) { "n 必须是 2 的幂" }
        val bits = 31 - Integer.numberOfLeadingZeros(n)
        for (i in 0 until n) rev[i] = Integer.reverse(i) ushr (32 - bits)
        for (i in 0 until n / 2) {
            val a = -2.0 * Math.PI * i / n
            wr[i] = Math.cos(a)
            wi[i] = Math.sin(a)
        }
    }

    fun forward(re: DoubleArray, im: DoubleArray) = transform(re, im, false)

    fun inverse(re: DoubleArray, im: DoubleArray) = transform(re, im, true)

    private fun transform(re: DoubleArray, im: DoubleArray, inv: Boolean) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val step = n / len
            var base = 0
            while (base < n) {
                var k = 0
                while (k < half) {
                    val idx = k * step
                    val c = wr[idx]
                    val s = if (inv) -wi[idx] else wi[idx]
                    val j = base + k + half
                    val tr = re[j] * c - im[j] * s
                    val ti = re[j] * s + im[j] * c
                    re[j] = re[base + k] - tr
                    im[j] = im[base + k] - ti
                    re[base + k] += tr
                    im[base + k] += ti
                    k++
                }
                base += len
            }
            len = len shl 1
        }
        if (inv) {
            val invN = 1.0 / n
            for (i in 0 until n) {
                re[i] *= invN
                im[i] *= invN
            }
        }
    }
}
