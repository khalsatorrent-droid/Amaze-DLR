package com.khalsatorrent.amazedlr.core

/**
 * Labels and plain-language status for the Boost mobile data limit.
 * A limit of [UNLIMITED] (0 MB) removes the cap; Boost then only stops for the reasons in its rules.
 */
object BoostLimit {
    const val UNLIMITED = 0

    /** Choices shown in Settings, with Unlimited first so the cap-free option is easy to find. */
    val options: List<Int> = listOf(UNLIMITED, 256, 512, 1024, 2048, 5120, 10240)

    fun isUnlimited(limitMb: Int): Boolean = limitMb <= 0

    fun label(limitMb: Int): String = when {
        isUnlimited(limitMb) -> "Unlimited"
        limitMb < 1024 -> "$limitMb MB"
        else -> "${limitMb / 1024} GB"
    }

    /** What Boost does and when it pauses. */
    fun intro(limitMb: Int, inBatterySaver: Boolean): String {
        val pauses = listOfNotNull(
            "at your limit".takeUnless { isUnlimited(limitMb) }, "while roaming", "on a VPN", "with Data Saver on", "with battery saver on".takeUnless { inBatterySaver }
        )
        return "Mobile data adds to Wi-Fi for more speed. Boost pauses ${pauses.dropLast(1).joinToString(", ")} and ${pauses.last()}. It uses mobile data and battery."
    }

    /** Sentence under the limit choices that explains what the current choice does. */
    fun note(limitMb: Int, monthly: Boolean): String = if (isUnlimited(limitMb)) {
        "No cap on mobile data. Boost keeps using it while mobile data is available and nothing else pauses it."
    } else {
        "Boost stops using mobile data after ${label(limitMb)} ${if (monthly) "a month" else "a day"} until the next ${if (monthly) "month" else "day"}."
    }

    /** Second line of the Boost status box. */
    fun usage(usedBytes: Long, limitMb: Int, monthly: Boolean): String {
        val used = Format.formatBytes(usedBytes)
        val period = if (monthly) "this month" else "today"
        return if (isUnlimited(limitMb)) {
            "Used $period: $used. Limit: Unlimited."
        } else {
            "Used $period: $used of ${label(limitMb)}."
        }
    }

    /** First and second line of the Boost status box: what Boost is doing, then how much data it used. */
    fun status(stateText: String, usedBytes: Long, limitMb: Int, monthly: Boolean): Pair<String, String> {
        val head = stateText.ifBlank { "Ready" }
        return head to usage(usedBytes, limitMb, monthly)
    }
}
