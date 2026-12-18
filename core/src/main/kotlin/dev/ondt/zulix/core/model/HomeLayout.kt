package dev.ondt.zulix.core.model

/**
 * Where each of the home screen's views goes: a tab, a button at the end of the top bar, or only
 * under More. A view is in one place at most, so choosing it for one place takes it from the other.
 * More lists every view that isn't a tab, top bar buttons included, so none can become unreachable.
 */
data class HomeLayout<T : Any>(val tabs: List<T>, val topBar: List<T>) {
    val canAddTab get() = tabs.size < MAX_TABS
    val canAddToTopBar get() = topBar.size < MAX_TOP_BAR

    /** These tabs, taking them from the top bar. There is always at least one tab. */
    fun withTabs(tabs: List<T>): HomeLayout<T> {
        val chosen = tabs.distinct().take(MAX_TABS).ifEmpty { return this }
        return HomeLayout(chosen, topBar - chosen.toSet())
    }

    /** These top bar buttons, taking them from the tabs, except for the last tab. */
    fun withTopBar(buttons: List<T>): HomeLayout<T> {
        val chosen = buttons.distinct().take(MAX_TOP_BAR)
        val rest = (tabs - chosen.toSet()).ifEmpty { return this }
        return HomeLayout(rest, chosen)
    }

    fun addTab(view: T) = if (canAddTab) withTabs(tabs + view) else this
    fun addToTopBar(view: T) = if (canAddToTopBar) withTopBar(topBar + view) else this

    /** Leaves [view] only under More, unless it's the last tab. */
    fun remove(view: T) = withTabs(tabs - view).withTopBar(topBar - view)

    companion object {
        /** Material allows five tabs, and one of them is More. */
        const val MAX_TABS = 4

        /** Two icons still leave room for a long title on a 360dp wide phone, even with a back arrow. */
        const val MAX_TOP_BAR = 2

        /**
         * Reads the saved names, skipping those [find] doesn't know, for example after going back to
         * an older version. Without saved buttons, as before they could be chosen, the top bar has
         * the default buttons that aren't tabs: until then, the @ button showed when Mentions wasn't a tab.
         */
        fun <T : Any> parse(
            tabs: String?, topBar: String?, find: (String) -> T?, defaultTabs: List<T>, defaultTopBar: List<T>,
        ): HomeLayout<T> {
            fun names(saved: String) = saved.split(',').mapNotNull(find).distinct()
            val chosenTabs = tabs?.let(::names)?.take(MAX_TABS)?.ifEmpty { null } ?: defaultTabs
            val buttons = topBar?.let(::names) ?: defaultTopBar
            return HomeLayout(chosenTabs, (buttons - chosenTabs.toSet()).take(MAX_TOP_BAR))
        }
    }
}
