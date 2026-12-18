package nl.giejay.mediaslider.view

/** Main-thread bookkeeping: a page is settled only once for a particular view and item. */
internal class PageSettlement {
    private var page: Any? = null
    private var item: Any? = null
    private var index = -1

    fun alreadySettled(position: Int, view: Any, model: Any): Boolean =
        index == position && page === view && item === model

    fun mark(position: Int, view: Any, model: Any) {
        index = position
        page = view
        item = model
    }

    fun clear() {
        index = -1
        page = null
        item = null
    }
}
