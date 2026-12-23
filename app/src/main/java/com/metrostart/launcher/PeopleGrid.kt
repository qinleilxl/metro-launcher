package com.metrostart.launcher

import kotlin.random.Random

internal const val MAX_PEOPLE = 200

/** Keep only a letter, never a whole display name or a numeric contact label. */
internal fun contactInitial(name: String?): String? {
    val text = name?.trimStart()?.takeIf { it.isNotEmpty() } ?: return null
    val first = text.codePointAt(0)
    if (!Character.isLetter(first)) return null
    return String(Character.toChars(Character.toUpperCase(first)))
}

/** A slot holds an index into the foreground snapshot or -1 for a shade.
 * The grid never retains a name, photo, or provider id. */
internal class PeopleGrid(width: Int, height: Int, private val layout: String,
                          private val random: Random = Random.Default) {
    private val single = width == 1 && height == 1
    private fun span(n: Int) = when {
        single -> 1
        layout == "dense" -> 2 * n
        layout == "sparse" -> n
        else -> (3 * n + 1) / 2
    }
    val cols = span(width)
    val rows = span(height)
    val slots = cols * rows
    private val circles = layout == "circles"
    private val canMerge = !circles && layout != "sparse" && rows >= 3 && cols >= 3
    private val content = IntArray(slots) { -1 }
    private val tones = IntArray(slots) { -1 }.also { cells ->
        for (i in cells.indices) cells[i] = nextTone(cells, i)
    }
    private val old = IntArray(slots)
    private val oldTones = IntArray(slots)
    private val cellCooldown = IntArray(slots)
    private val photoCooldown = IntArray(MAX_PEOPLE)
    private var photos = -1
    private var total = 0
    private var last = -1
    private var hold = 0
    private var mergeCooldown = 0
    var merged = -1
        private set
    var oldMerged = -1
        private set

    private fun reserved(i: Int) = layout != "sparse" && slots > 1 &&
        (i == slots - cols || circles && i == slots - 2 * cols)
    fun inBlock(i: Int, anchor: Int) = anchor >= 0 &&
        (i == anchor || i == anchor + 1 || i == anchor + cols || i == anchor + cols + 1)
    fun index(i: Int, previous: Boolean = false) = if (previous) old[i] else content[i]
    fun tone(i: Int, previous: Boolean = false) = if (previous) oldTones[i] else tones[i]
    fun changed(i: Int) = old[i] != content[i] || oldTones[i] != tones[i]

    private fun snapshot() {
        content.copyInto(old)
        tones.copyInto(oldTones)
        oldMerged = merged
    }

    fun bind(photoCount: Int, initialCount: Int) {
        val count = photoCount + initialCount
        if (photos == photoCount && total == count) return
        photos = photoCount
        total = count
        last = -1
        merged = -1
        hold = 0
        mergeCooldown = 0
        cellCooldown.fill(0)
        photoCooldown.fill(0)
        content.fill(-1)
        // Show a real photo immediately instead of waiting for the first timer event.
        // Initials are an opt-in extension. Leave the caption cell free.
        var next = 0
        for (offset in 0 until slots) {
            if (next >= total) break
            val i = (offset + cols / 2) % slots
            if (!reserved(i)) content[i] = next++
        }
        snapshot()
    }

    private fun freePhoto(): Int? = (0 until photos).filter { it !in content && photoCooldown[it] == 0 }.randomOrNull(random)
    // Prefer distinct neighbouring panes without changing any other cell mid-flip.
    private fun nextTone(cells: IntArray, i: Int): Int {
        val start = random.nextInt(4)
        var best = -1
        var fewest = 5
        for (offset in 0..3) {
            val tone = (start + offset) % 4
            if (tone == cells[i]) continue
            var same = 0
            if (i % cols > 0 && cells[i - 1] == tone) same++
            if (i % cols < cols - 1 && cells[i + 1] == tone) same++
            if (i >= cols && cells[i - cols] == tone) same++
            if (i + cols < cells.size && cells[i + cols] == tone) same++
            if (same == 0) return tone
            if (same < fewest) { fewest = same; best = tone }
        }
        return best
    }
    private fun clear(i: Int) {
        val face = content[i]
        if (face in 0 until photos) {
            photoCooldown[face] = 3
            cellCooldown[i] = 3
        }
        content[i] = -1
        tones[i] = nextTone(tones, i)
    }

    private fun tryMerge(): Boolean {
        if (photos == 0) return false
        val empty = ArrayList<Int>()
        val one = ArrayList<Pair<Int, Int>>()
        for (i in content.indices) {
            if (i / cols == rows-1 || i % cols == cols-1 || inBlock(slots-cols,i)) continue
            val block = intArrayOf(i,i+1,i+cols,i+cols+1)
            if (block.any { cellCooldown[it] > 0 }) continue
            val faces = block.map { content[it] }.filter { it in 0 until photos }
            when (faces.size) {
                0 -> empty.add(i)
                1 -> one.add(i to faces.first())
            }
        }
        val unused = freePhoto()
        val (anchor,photo) = if (empty.isNotEmpty() && unused != null) empty.random(random) to unused
            else one.randomOrNull(random) ?: return false
        merged = anchor
        hold = 5
        for (i in content.indices) if (inBlock(i,anchor)) content[i] = -1
        content[anchor] = photo
        return true
    }

    private fun tickDown(timers: IntArray) {
        for (i in timers.indices) if (timers[i] > 0) timers[i]--
    }

    /** One visible two-second beat. A 2x2 feature is a single flipping surface. */
    fun advance() {
        snapshot()
        tickDown(cellCooldown)
        tickDown(photoCooldown)
        if (slots == 1) {
            val count = if (photos > 0) photos else total
            if (count > 1) content[0] = (content[0] + 1) % count
            return
        }
        if (mergeCooldown > 0) mergeCooldown--
        if (merged >= 0 && --hold == 0) {
            for (i in content.indices) if (inBlock(i,merged)) clear(i)
            merged = -1
            mergeCooldown = 8
            return
        }
        if (canMerge && merged < 0 && mergeCooldown == 0 && random.nextDouble() < .08 && tryMerge()) return
        val available = content.indices.filter { !inBlock(it,merged) && it != last && cellCooldown[it] == 0 }
        val photo = freePhoto()
        // Restore a lone photo promptly after its cooldown. Do not duplicate it.
        val prefer = if (photo != null && content.none { it in 0 until photos })
            available.filter { !reserved(it) } else emptyList()
        val i = prefer.randomOrNull(random) ?: available.randomOrNull(random) ?: return
        last = i
        if (reserved(i) || content[i] in 0 until photos) {
            clear(i)
        } else {
            val initial = if (total > photos) (photos until total).filter { it !in content }.randomOrNull(random) else null
            val next = photo ?: initial
            if (next != null) content[i] = next else clear(i)
        }
    }

    companion object {
        const val INTERVAL_SECONDS = 2
        const val FLIP_MS = 400L
    }
}
