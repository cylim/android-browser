package app.jrny.browser.tab

/**
 * Which browser window: the first (`MainActivity`) or the second (`SecondWindowActivity`). There
 * are two window classes and at most two windows, so the class names the window, and a Tab's
 * [column] in the database says which window it belongs to (ADR 0018).
 */
enum class WindowSlot(val column: Int) {
    First(0),
    Second(1);

    val other: WindowSlot get() = if (this == First) Second else First

    companion object {
        fun of(column: Int): WindowSlot = if (column == Second.column) Second else First
    }
}
