package app.jrny.browser.ui

import app.jrny.browser.download.Download

/**
 * The download the bar over the page names: [requested], from [url], asked for at [since] in
 * milliseconds since the epoch. The bar shows the name its row got on the Downloads list, which
 * tells two files of one name apart, such as "small (1).bin".
 */
data class StartedDownload(val url: String, val requested: String, val since: Long = System.currentTimeMillis()) {
    /** Its row on [downloads], once listed: the newest from [url] since it was asked for. */
    fun rowIn(downloads: List<Download>): Download? =
        downloads.filter { it.url == url && it.startedAt >= since - CLOCK_SLACK_MS }.maxByOrNull { it.startedAt }

    private companion object {
        /** The row's time is taken a moment after the tap, on another thread: a second either way is the same download. */
        const val CLOCK_SLACK_MS = 1_000L
    }
}
