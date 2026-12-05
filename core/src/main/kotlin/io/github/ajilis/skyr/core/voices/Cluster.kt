/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/voices/cluster.ts and floor.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 * Only change: the graph is built on at most 400 windows instead of 800, for a phone's processor.
 */
package io.github.ajilis.skyr.core.voices

import kotlin.math.sqrt

/**
 * Groups voice embeddings into speakers without being told how many there are.
 *
 * Spectral clustering on a pruned cosine-affinity graph, the count from the largest eigengap of its Laplacian, tried at
 * several pruning levels and the best-separated kept (NME-SC, Park et al. 2019). Yogurt measured it on a 57-minute
 * call with six remote speakers: six found (a fixed distance threshold found 9 to 128 "speakers" on the same call).
 *
 * Then groups whose average voices are this alike are one person: two different people never came out above 0.50,
 * two halves of one person's speech never below 0.84. This keeps a lone person one speaker (the eigengap always offers
 * at least two).
 */
private const val SAME_PERSON = 0.7
private val PRUNING = doubleArrayOf(0.02, 0.04, 0.06, 0.08, 0.1, 0.15, 0.2)
private const val K_MAX = 10
/** past this many windows the graph is built on an even sample (the eigensolver grows with the cube); the rest join by nearest centre */
const val MAX_POINTS = 400
private const val KMEANS_STARTS = 10

private fun unit(v: DoubleArray): DoubleArray { var n = 0.0; for (x in v) n += x * x; n = sqrt(n).takeIf { it > 0 } ?: 1.0; return DoubleArray(v.size) { v[it] / n } }
private fun dot(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }
private fun mean(rows: List<DoubleArray>, dim: Int): DoubleArray { val m = DoubleArray(dim); for (r in rows) for (i in 0 until dim) m[i] += r[i] / rows.size; return m }

/** a small seeded generator, so the same meeting always comes out the same */
private class Lcg(seed: Long) {
    private var s = seed and 0xFFFFFFFFL
    fun next(): Double { s = (s * 1664525 + 1013904223) and 0xFFFFFFFFL; return s / 4294967296.0 }
}

/** k-means with k-means++ starts, the best of several: the labels */
fun kmeans(points: List<DoubleArray>, k: Int, starts: Int = KMEANS_STARTS, seed: Long = 1): IntArray {
    val n = points.size
    val rnd = Lcg(seed)
    if (k >= n) return IntArray(n) { it }
    fun dist(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) { val d = a[i] - b[i]; s += d * d }; return s }
    var best: IntArray? = null
    var bestCost = Double.MAX_VALUE
    repeat(starts) {
        val centres = mutableListOf(points[(rnd.next() * n).toInt()])
        while (centres.size < k) {
            val d = points.map { p -> centres.minOf { c -> dist(p, c) } }
            var r = rnd.next() * d.sum()
            var i = 0
            while (i < n - 1) { r -= d[i]; if (r <= 0) break; i++ }
            centres += points[i]
        }
        var labels = IntArray(n) { -1 }
        for (iter in 0 until 100) {
            val next = IntArray(n) { p -> var b = 0; var bd = Double.MAX_VALUE; centres.forEachIndexed { j, c -> val x = dist(points[p], c); if (x < bd) { bd = x; b = j } }; b }
            val moved = next.indices.any { next[it] != labels[it] }
            labels = next
            for (j in 0 until k) { val mine = points.filterIndexed { i, _ -> labels[i] == j }; if (mine.isNotEmpty()) centres[j] = mean(mine, points[0].size) }
            if (!moved) break
        }
        val cost = points.indices.sumOf { dist(points[it], centres[labels[it]]) }
        if (cost < bestCost) { bestCost = cost; best = labels }
    }
    return best!!
}

/** one pruning level: the count from the eigengap, how well it separates (smaller is better), and the labels */
class Level(val k: Int, val ratio: Double, val labels: IntArray)

fun spectral(affinity: Array<DoubleArray>, p: Double): Level {
    val n = affinity.size
    val keep = maxOf(2, (p * n).toInt())
    // each row keeps only its strongest links, then made symmetric
    val pruned = affinity.map { row ->
        val cut = row.sortedDescending()[minOf(keep, n) - 1]
        DoubleArray(n) { j -> if (row[j] >= cut) row[j] else 0.0 }
    }
    val sym = Array(n) { i -> DoubleArray(n) { j -> (pruned[i][j] + pruned[j][i]) / 2 } }
    val d = DoubleArray(n) { i -> 1 / sqrt(sym[i].sum() + 1e-9) }
    val lap = Array(n) { i -> DoubleArray(n) { j -> (if (i == j) 1.0 else 0.0) - d[i] * sym[i][j] * d[j] } }
    val eig = SymmetricEigen(lap)
    val vals = eig.values
    val kmax = minOf(K_MAX, n - 1)
    val gaps = DoubleArray(kmax) { i -> vals[i + 1] - vals[i] }
    // at least two: the gap after the first eigenvalue only says the graph is connected
    var k = 2
    for (i in 2..kmax) if (gaps[i - 1] > gaps[k - 1]) k = i
    val ratio = p / (gaps[k - 1] + 1e-9)
    val rows = List(n) { r -> unit(DoubleArray(k) { c -> eig.vectors[r][c] }) }
    return Level(k, ratio, kmeans(rows, k))
}

/**
 * The pruning levels side by side on the processor's cores: each is an eigendecomposition of up to 400 by 400, most of
 * the wait once the listening is done. The answer is the same as one after another.
 */
fun spectralLevels(affinity: Array<DoubleArray>, levels: DoubleArray): List<Level> =
    levels.toList().parallelStream().map { spectral(affinity, it) }.collect(java.util.stream.Collectors.toList())

/**
 * Speaker labels (0 = the one heard most) for each embedding, and how many speakers. [anchors]: the embeddings to
 * build the groups from (windows of longer turns, which carry a clearer voice); the others take the nearest group.
 * [levels]: works out the pruning levels, by default one after another.
 */
fun clusterVoices(
    embeddings: List<FloatArray>,
    anchors: List<Int>? = null,
    levels: (Array<DoubleArray>, DoubleArray) -> List<Level> = ::spectralLevels,
): Pair<Int, IntArray> {
    val n = embeddings.size
    if (n == 0) return 0 to IntArray(0)
    val dim = embeddings[0].size
    val raw = embeddings.map { e -> unit(DoubleArray(dim) { e[it].toDouble() }) }
    // centred: what every window shares (the room, the phone's microphone) is taken off, leaving the voice
    val centre = mean(raw, dim)
    val x = raw.map { v -> unit(DoubleArray(dim) { v[it] - centre[it] }) }
    var use: List<Int> = if (anchors != null && anchors.size >= 10) anchors else raw.indices.toList()
    if (use.size > MAX_POINTS) { val step = use.size.toDouble() / MAX_POINTS; val all = use; use = List(MAX_POINTS) { all[(it * step).toInt()] } }
    if (use.size < 4) return 1 to IntArray(n)

    val pts = use.map { x[it] }
    val affinity = Array(pts.size) { i -> DoubleArray(pts.size) { j -> maxOf(0.0, dot(pts[i], pts[j])) } }
    val best = levels(affinity, PRUNING).minBy { it.ratio }

    // every embedding joins the nearest group centre
    val cs = List(best.k) { c -> unit(mean(use.filterIndexed { j, _ -> best.labels[j] == c }.map { x[it] }.ifEmpty { listOf(DoubleArray(dim)) }, dim)) }
    var labels = IntArray(n) { i -> var b = 0; cs.forEachIndexed { j, c -> if (dot(x[i], c) > dot(x[i], cs[b])) b = j }; b }

    // groups that are the same voice become one (raw embeddings: centring would make a lone voice look like noise)
    val groups = labels.distinct()
    fun rawCentre(g: Int) = unit(mean(raw.filterIndexed { i, _ -> labels[i] == g }, dim))
    val parent = groups.associateWith { it }.toMutableMap()
    fun root(g: Int): Int = if (parent[g] == g) g else root(parent.getValue(g))
    for (a in groups.indices) for (b in a + 1 until groups.size) {
        if (dot(rawCentre(groups[a]), rawCentre(groups[b])) > SAME_PERSON) parent[root(groups[b])] = root(groups[a])
    }
    labels = IntArray(n) { root(labels[it]) }

    // 0 for the one heard most, then 1, 2…
    val size = labels.toList().groupingBy { it }.eachCount()
    val rank = size.entries.sortedByDescending { it.value }.mapIndexed { i, e -> e.key to i }.toMap()
    return rank.size to IntArray(n) { rank.getValue(labels[it]) }
}

/**
 * A floor on how much speech a voice needs to be someone. The grouping always offers at least two voices and splits
 * further on little audio: a wrong extra speaker is worse than one too few, so a voice with a few seconds or a single
 * line is put with the nearest voice that has enough.
 */
const val VOICE_MIN_MS = 8000
private const val VOICE_MIN_LINES = 2

class FloorLine(val voice: Int, val ms: Long, val emb: DoubleArray)

/** each line's voice (0 = the one heard most) and how many voices there are */
fun foldSmall(lines: List<FloorLine>): Pair<IntArray, Int> {
    if (lines.isEmpty()) return IntArray(0) to 0
    class Heard(var ms: Long = 0, var lines: Int = 0, val sum: DoubleArray)
    val heard = LinkedHashMap<Int, Heard>()
    for (l in lines) {
        val h = heard.getOrPut(l.voice) { Heard(sum = DoubleArray(l.emb.size)) }
        val e = unit(l.emb)
        h.ms += l.ms; h.lines++
        for (i in e.indices) h.sum[i] += e[i]
    }
    val real = heard.filter { (_, h) -> h.ms >= VOICE_MIN_MS && h.lines >= VOICE_MIN_LINES }.keys.sortedByDescending { heard.getValue(it).ms }
    if (real.isEmpty()) return IntArray(lines.size) to 1
    val centres = real.map { unit(heard.getValue(it).sum) }
    val voices = IntArray(lines.size) { i ->
        val l = lines[i]
        if (l.voice in real) real.indexOf(l.voice)
        else { val e = unit(l.emb); var b = 0; centres.forEachIndexed { j, c -> if (dot(e, c) > dot(e, centres[b])) b = j }; b }
    }
    return voices to real.size
}
