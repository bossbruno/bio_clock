package com.TheDen.bio_clock

/** One best score per employee, preserving enrolment order for ties. */
internal class FaceIndex {
    private val samples = linkedMapOf<String, MutableList<FloatArray>>()
    val size get() = samples.size
    var count = 0
        private set

    fun add(id: String, vector: FloatArray) {
        require(vector.size == 128 && vector.all { it.isFinite() }) { "Invalid face template." }
        samples.getOrPut(id) { mutableListOf() }.add(vector.copyOf())
        count++
    }

    data class Match(val key: String, val value: Double)

    fun topTwo(probe: FloatArray): List<Match> {
        var first: String? = null
        var second: String? = null
        var high = Double.NEGATIVE_INFINITY
        var next = Double.NEGATIVE_INFINITY
        for ((id, vectors) in samples) {
            var best = -1.0
            for (i in vectors.indices) best = maxOf(best, score(probe, vectors[i]))
            if (best > high) {
                second = first
                next = high
                first = id
                high = best
            } else if (best > next) {
                second = id
                next = best
            }
        }
        return listOfNotNull(first?.let { Match(it, high) }, second?.let { Match(it, next) })
    }

    companion object {
        fun score(a: FloatArray, b: FloatArray) = a.indices.sumOf { a[it].toDouble() * b[it] }
    }
}
