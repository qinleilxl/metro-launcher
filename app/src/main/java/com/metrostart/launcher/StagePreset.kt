package com.metrostart.launcher

/** Only launcher components and relative geometry. No task IDs, window contents or user intents. */
data class StagePreset(
    val apps: List<String>,
    val railWidth: Float,
    val railPosition: Float,
    val railOnRight: Boolean = false
) {
    init {
        require(apps.size in 1..WindowSizing.MAX_WINDOWS)
        require(apps.all { AppInstance.component(it) != null })
        require(apps.distinctBy { it.substringBefore('/') }.size == apps.size)
        require(railWidth in 0f..1f && railPosition in 0f..WindowSizing.MAX_WINDOWS.toFloat())
    }

    /** If the main app was removed, promote the first available preview. Never guess
     * between multiple launcher aliases, nor launch a different package or profile. */
    internal fun resolve(available: List<String>): List<String> {
        val index = AppIndex(available) { it }
        return apps.mapNotNull(index::resolve)
    }

    internal fun tile(id: String, title: String) =
        Tile("workspace:$id", title = title, workspace = this)

    companion object {
        /** Live edits belong to an existing pin. An absent ID means the tile was removed. */
        internal fun update(tiles: List<Tile>, edits: Map<String, StagePreset>): List<Tile> {
            if (edits.isEmpty()) return tiles
            return tiles.map { tile ->
                val preset = edits[tile.id]
                if (tile.workspace == null || preset == null || tile.workspace == preset) tile
                else tile.copy(workspace = preset)
            }
        }

        /** Pinning the same named combination again refreshes its geometry in place. */
        internal fun merge(tiles: List<Tile>, incoming: Tile): List<Tile> {
            val preset = requireNotNull(incoming.workspace)
            val existing = tiles.find { it.id == incoming.id }
                ?: tiles.find { it.workspace?.apps == preset.apps && it.title == incoming.title }
                ?: return tiles + incoming
            return tiles.map { if (it === existing) it.copy(workspace = preset, title = incoming.title) else it }
        }
    }
}

/** Observe complete boards only. Loading a subset (e.g. a temporarily missing
 * profile) or tearing down the last pane must not rewrite a saved workspace. */
internal class StagePin {
    var id: String? = null
        private set
    private var last: StagePreset? = null

    fun bind(tile: String?, initial: StagePreset?) {
        id = tile?.takeIf { it.startsWith("workspace:") && initial != null }
        last = initial
    }

    fun changed(current: StagePreset?, save: (String, StagePreset) -> Unit) {
        val tile = id ?: return
        if (current == null || last == current) return
        last = current
        save(tile, current)
    }
}

/** The saved tile defines membership. Each tile has its own live order, but
 * there can only be one window per app instance, even across different tiles. */
internal class StageSessions<T : Any>(private val release: (T) -> Unit) {
    private val orders = mutableMapOf<String, List<String>>()
    private val parked = linkedMapOf<String, T>()

    fun remember(tile: String?, order: List<String>) {
        if (tile == null) return
        if (order.isEmpty()) orders.remove(tile) else orders[tile] = order
    }

    fun order(tile: String?, available: List<String>): List<String> {
        val last = orders[tile] ?: return available
        if (last.first() !in available) return available
        return last.filter { it in available } + available.filterNot { it in last }
    }

    // Take incoming windows before parking outgoing ones, so even two full
    // boards can trade places without evicting a task needed by the other.
    fun take(component: String): T? {
        val instance = component.substringBefore('/')
        val key = parked.keys.firstOrNull { it.substringBefore('/') == instance } ?: return null
        val item = parked.remove(key) ?: return null
        if (key == component) return item
        // A different launcher alias can have a different entry point.
        release(item)
        return null
    }

    fun park(component: String, item: T) {
        take(component)?.let(release)
        parked[component] = item
        if (parked.size > WindowSizing.MAX_PARKED) release(parked.remove(parked.keys.first())!!)
    }

    fun forEachParked(action: (T) -> Unit) = parked.values.forEach(action)

    fun releaseParked() {
        forEachParked(release)
        parked.clear()
    }
}
