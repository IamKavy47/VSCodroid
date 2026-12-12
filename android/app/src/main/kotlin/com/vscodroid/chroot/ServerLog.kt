package com.vscodroid.chroot

/** The last few hundred lines the launch command printed, kept in memory for the log screen. */
object ServerLog {
    private const val MAX_LINES = 500
    private val lines = ArrayDeque<String>()

    @Synchronized
    fun append(line: String) {
        if (lines.size >= MAX_LINES) lines.removeFirst()
        lines.addLast(line)
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    @Synchronized
    fun tail(count: Int): String = lines.toList().takeLast(count).joinToString("\n")

    @Synchronized
    fun clear() = lines.clear()
}
