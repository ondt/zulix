package dev.ondt.zulix.core.model

/**
 * The home screen's tabs. Every other view is only under More, which is always the last tab,
 * so none can become unreachable. There is always at least one tab besides More.
 */
data class HomeLayout<T : Any>(val tabs: List<T>) {
    val canAddTab get() = tabs.size < MAX_TABS

    /** These tabs, unless that leaves none. */
    fun withTabs(tabs: List<T>): HomeLayout<T> {
        val chosen = tabs.distinct().take(MAX_TABS).ifEmpty { return this }
        return HomeLayout(chosen)
    }

    fun addTab(view: T) = if (canAddTab) withTabs(tabs + view) else this

    /** Leaves [view] only under More, unless it's the last tab. */
    fun remove(view: T) = withTabs(tabs - view)

    /** Of [all] the views, in their order, those that aren't tabs. */
    fun onlyUnderMore(all: List<T>): List<T> = all - tabs.toSet()

    companion object {
        /** Material allows five tabs, and one of them is More. */
        const val MAX_TABS = 4

        /**
         * Reads the saved names, skipping those [find] doesn't know, for example after going back to
         * an older version. Versions 0.9.0 to 0.10.4 also saved top bar buttons; those aren't read,
         * so the views they had are under More with the rest.
         */
        fun <T : Any> parse(tabs: String?, find: (String) -> T?, defaultTabs: List<T>): HomeLayout<T> =
            HomeLayout(tabs?.split(',')?.mapNotNull(find)?.distinct()?.take(MAX_TABS)?.ifEmpty { null } ?: defaultTabs)
    }
}
