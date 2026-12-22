package com.hippo.ehviewer.translation

/** Order a hidden full-gallery run of the local AI engine by stage instead of by page. In the
 * background only one stage's models fit, so every page alone would load detection, OCR, the GGUF
 * and text removal again. A few pages at a time load each of them once. Main thread only.
 *
 * Recognized pages wait in [PreparedPageCache]. If memory pressure drops them, the last step simply
 * does all the work of the page. */
internal class NativeStageBatch(private val maxPages: Int = 4, private val maxBytes: Long = 56L * 1024 * 1024) {
    enum class Phase { RECOGNIZE, TRANSLATE, FINISH }
    data class Step(val page: Int, val phase: Phase)

    private val keys = linkedMapOf<Int, String>()
    private val translated = mutableSetOf<Int>()
    private val steps = ArrayDeque<Int>()
    private var phase = Phase.RECOGNIZE
    private var bytes = 0L
    private var largest = 0L

    fun key(page: Int): String? = keys[page]

    /** The page has text and its preparation was cached under [key]. */
    fun recognized(page: Int, key: String, size: Long) {
        keys[page] = key
        bytes += size
        largest = maxOf(largest, size)
    }

    fun translated(page: Int) { translated.add(page) }
    /** A region still missing after its inference must not load the GGUF again for the last step. */
    fun isTranslated(page: Int) = page in translated

    /** [unfinished] returns the next page to recognize which is not among the given ones. */
    fun next(unfinished: (Set<Int>) -> Int?): Step? {
        if (phase == Phase.RECOGNIZE) {
            if (keys.size < maxPages && (keys.isEmpty() || bytes + largest <= maxBytes))
                unfinished(keys.keys)?.let { return Step(it, phase) }
            begin(Phase.TRANSLATE)
        }
        if (phase == Phase.TRANSLATE) {
            steps.removeFirstOrNull()?.let { return Step(it, phase) }
            begin(Phase.FINISH)
        }
        steps.removeFirstOrNull()?.let { return Step(it, phase) }
        val finished = keys.isNotEmpty()
        clear()
        return if (finished) next(unfinished) else null
    }

    private fun begin(next: Phase) {
        phase = next
        steps.clear()
        steps.addAll(keys.keys)
    }

    fun clear() {
        keys.clear(); translated.clear(); steps.clear()
        phase = Phase.RECOGNIZE
        bytes = 0; largest = 0
    }
}
