package studio.ai.buh.logic

/**
 * Applies the change [before] → [after] (items added, changed or removed, matched by [id]) onto
 * this newer list, keeping everything else in it as it is now.
 */
fun <T> List<T>.rebase(before: List<T>, after: List<T>, id: (T) -> String): List<T> {
    if (before == after) return this
    val old = before.associateBy(id)
    val new = after.associateBy(id)
    val out = mapNotNull { cur ->
        val k = id(cur)
        val next = new[k]
        when {
            next == null -> if (k in old) null else cur
            old[k] != next -> next
            else -> cur
        }
    }
    val have = out.mapTo(HashSet(), id)
    return out + after.filter { id(it) !in have && id(it) !in old }
}
