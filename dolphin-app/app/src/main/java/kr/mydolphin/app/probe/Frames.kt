package kr.mydolphin.app.probe

import kotlin.math.abs
import kotlin.math.sqrt

/** 카메라 프레임 계산. 안드로이드 기능을 쓰지 않아 PC에서 시험할 수 있다. */
object Frames {
    data class Stats(val brightness: Int, val contrast: Int, val color: Double) {
        /** 완전히 한 가지 밝기면 실제 영상이 아닐 가능성이 크다. */
        val looksBlank get() = contrast < 2
    }

    fun nv21Size(w: Int, h: Int) = w * h * 3 / 2

    fun stats(nv21: ByteArray, w: Int, h: Int): Stats {
        val n = w * h
        var sum = 0L; var sq = 0L; var count = 0
        for (i in 0 until n step 97) {
            val v = nv21[i].toInt() and 0xff
            sum += v; sq += v * v; count++
        }
        val mean = sum.toDouble() / count
        val sd = sqrt((sq.toDouble() / count - mean * mean).coerceAtLeast(0.0))
        var c = 0L; var cc = 0
        for (i in n until nv21Size(w, h) step 53) { c += abs((nv21[i].toInt() and 0xff) - 128); cc++ }
        return Stats(mean.toInt(), sd.toInt(), Math.round(c * 10.0 / cc) / 10.0)
    }

    /** 데이터 길이로 해상도를 알아낸다. HAL이 알려준 크기가 길이와 맞으면 그것을 우선한다. */
    fun sizeFor(length: Int, w: Int, h: Int): Pair<Int, Int>? = when {
        w > 0 && h > 0 && nv21Size(w, h) <= length -> w to h
        length >= nv21Size(5120, 960) -> 5120 to 960
        length >= nv21Size(1280, 960) -> 1280 to 960
        length >= nv21Size(1280, 720) -> 1280 to 720
        else -> null
    }
}
