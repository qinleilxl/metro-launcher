package com.metrostart.launcher

/** A pinned app may be represented by a Metro shortcut or by its Android component.
 * A group owns each of its members, including the hidden faces. Widget instances
 * and non-app tools have their own ids and never compete with their host apps. */
internal class TileRules(private val key: (String) -> String) {
    /** Resolve aliases and hidden members once per list refresh, not on every bind. */
    fun faceIds(tiles: List<Tile>): Map<String, String> = buildMap {
        for (tile in tiles) {
            if (tile.simple) put(key(tile.id), tile.id)
            else for (id in tile.members) if (id.isNotBlank()) put(key(id), id)
        }
    }

    fun owner(tiles: List<Tile>, id: String): Tile? {
        val wanted = key(id)
        return tiles.firstOrNull { tile ->
            if (tile.folder || tile.stack) tile.members.any { it.isNotEmpty() && key(it) == wanted }
            else key(tile.id) == wanted
        }
    }

    fun additions(tiles: List<Tile>, candidates: List<String>): List<String> {
        val used = HashSet<String>()
        for (tile in tiles) {
            if (tile.stack || tile.folder) tile.members.filter(String::isNotEmpty).forEach { used.add(key(it)) }
            else used.add(key(tile.id))
        }
        return candidates.filter { it.isNotBlank() && used.add(key(it)) }
    }

    /** Reconcile a saved layout, a history snapshot, or a new grouping in one pass.
     * The edited group wins, then existing groups in visual order, then loose tiles.
     * Only the vacated positions disappear. Unrelated tiles are not compacted. */
    fun unique(input: List<Tile>, edited: String? = null, grid: BoardGrid = TileGrid): List<Tile> {
        val used = HashSet<String>()
        val kept = arrayOfNulls<Tile>(input.size)
        val tools = linkedSetOf<String>()
        val groups = input.indices.filter { input[it].folder || input[it].stack }
        for (i in groups.sortedBy { input[it].id != edited }) {
            val group = input[i]
            val slots = group.members.map { id ->
                when {
                    id.isBlank() -> ""
                    !Tile(id).appTile -> { if (Tile(id).simple) tools.add(id); "" }
                    used.add(key(id)) -> id
                    else -> ""
                }
            }
            kept[i] = TileGrid.regroup(group, slots)
        }
        for ((i,tile) in input.withIndex()) {
            if (!tile.folder && !tile.stack && used.add(key(tile.id))) kept[i] = tile
        }
        val result = kept.filterNotNull().toMutableList()
        for (tool in tools) if (used.add(key(tool))) result.add(Tile(tool))
        return if (result == input) input else grid.normalize(result)
    }
}
