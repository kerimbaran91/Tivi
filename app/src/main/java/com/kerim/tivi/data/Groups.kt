package com.kerim.tivi.data

/**
 * Group management like TiviMate: sort mode, hidden groups, manual order and
 * whether groups the provider adds later are shown. Kinds: "tv", "movie", "series".
 */
object Groups {
    const val DEFAULT = "default"; const val PLAYLIST = "playlist"; const val NAME = "name"; const val MANUAL = "manual"

    private class Memo(val key: String, val ver: Int, val src: List<String>, val out: List<String>, val hidden: Set<String>)
    private val memo = HashMap<String, Memo>()

    private fun pid() = Repo.store.active()?.id ?: ""

    /** Registers groups seen for the first time; hides them if "show new groups" is off */
    @Synchronized
    private fun learn(pid: String, kind: String, all: List<String>) {
        val st = Repo.store
        val known = st.grpKnown(pid, kind)
        if (known == null) { if (all.isNotEmpty()) st.setGrpKnown(pid, kind, all.toSet()); return }
        val fresh = all.filter { it !in known }
        if (fresh.isEmpty()) return
        if (!st.grpShowNew(pid, kind)) st.setGrpHidden(pid, kind, st.grpHidden(pid, kind) + fresh)
        st.setGrpKnown(pid, kind, known + fresh)
    }

    /** All groups in the chosen order (hidden ones included) – for the management page */
    fun ordered(kind: String, all: List<String>): List<String> {
        val pid = pid(); val st = Repo.store
        return when (st.grpSort(pid, kind)) {
            NAME -> all.sortedWith(String.CASE_INSENSITIVE_ORDER)
            MANUAL -> {
                val pos = st.grpOrder(pid, kind).withIndex().associate { it.value to it.index }
                all.withIndex().sortedWith(compareBy({ pos[it.value] ?: (100000 + it.index) })).map { it.value }
            }
            else -> all
        }
    }

    /** Groups to show, ordered and without hidden ones */
    @Synchronized
    fun visible(kind: String, all: List<String>): List<String> {
        val pid = pid(); val st = Repo.store
        val m = memo[kind]
        if (m != null && m.key == pid && m.ver == st.grpVer && m.src === all) return m.out
        learn(pid, kind, all)
        val hidden = st.grpHidden(pid, kind)
        val out = ordered(kind, all).filter { it !in hidden }
        memo[kind] = Memo(pid, st.grpVer, all, out, hidden)
        return out
    }

    fun hidden(kind: String): Set<String> = Repo.store.grpHidden(pid(), kind)
    fun isHidden(kind: String, g: String) = g in hidden(kind)
}
