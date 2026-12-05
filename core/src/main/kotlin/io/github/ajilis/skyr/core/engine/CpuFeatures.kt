package io.github.ajilis.skyr.core.engine

import java.io.File

/**
 * What the processor offers, from the "Features" lines of /proc/cpuinfo (Linux, so Android): only what every core
 * lists, since work moves between cores. Empty where the file can't be read. The native engines use it to pick the
 * build of their library that the processor can run.
 */
object CpuFeatures {
    val all: Set<String> by lazy { read(File("/proc/cpuinfo")) }

    /** the int8 dot product (asimddp) and half-precision vector maths (asimdhp): ARMv8.2, phones from 2018 on */
    val armv82: Boolean get() = "asimddp" in all && "asimdhp" in all

    fun read(cpuinfo: File): Set<String> = try {
        cpuinfo.readLines()
            .filter { it.startsWith("Features") }
            .map { line -> line.substringAfter(':').trim().split(Regex("\\s+")).toSet() }
            .reduceOrNull { every, core -> every intersect core }
            .orEmpty()
    } catch (e: Exception) {
        emptySet()
    }
}
