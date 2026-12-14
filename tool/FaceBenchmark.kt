package com.TheDen.bio_clock

import kotlin.random.Random
import kotlin.system.measureNanoTime
import kotlin.math.sqrt

// Standalone JVM benchmark. No camera, staff data or production database.
fun main() {
    val random = Random(42)
    fun sample(): FloatArray {
        val a = FloatArray(128) { random.nextFloat() * 2 - 1 }
        val norm = sqrt(a.sumOf { it.toDouble() * it })
        return FloatArray(128) { (a[it] / norm).toFloat() }
    }
    for (n in listOf(1, 100, 1000, 5000, 10000)) {
        val index = FaceIndex()
        val rows = List(n * 3) { (it / 3).toString() to sample() }
        rows.forEach { (id, v) -> index.add(id, v) }
        fun reference(p: FloatArray): List<FaceIndex.Match> {
            val best = mutableMapOf<String, Double>()
            for ((id,v) in rows) best[id] = maxOf(best[id] ?: -1.0, p.indices.sumOf { p[it].toDouble() * v[it] })
            return best.entries.sortedByDescending { it.value }.take(2).map { FaceIndex.Match(it.key,it.value) }
        }
        val times = mutableListOf<Long>()
        repeat(40) { i ->
            val p = if (i % 2 == 0) sample() else rows.random(random).second
            val expected = reference(p)
            val elapsed = measureNanoTime { check(index.topTwo(p) == expected) }
            if (i >= 10) times.add(elapsed)
        }
        times.sort()
        println("$n workers: 40/40 identical, median ${times[15]/1e6} ms, p95 ${times[28]/1e6} ms")
    }
}
