package dev.dyna.nullblock

import android.os.Build

/** What the app runs on, for the few things that are only safe or only wanted on one side. */
internal object Host {
    /** Android in a container on a Linux computer, which is how the desktop package runs it. It signs its name into the build. */
    val isWaydroid = isWaydroid(listOf(Build.BRAND, Build.MANUFACTURER, Build.DEVICE, Build.PRODUCT, Build.MODEL))

    /** Any computer. An image that pretends to be a phone still has the processor of a computer. */
    val isDesktop = isWaydroid || isX86(Build.SUPPORTED_ABIS.orEmpty().toList())

    fun isWaydroid(names: List<String?>) = names.any { it != null && it.contains("waydroid", ignoreCase = true) }
    fun isX86(abis: List<String>) = abis.firstOrNull().orEmpty().startsWith("x86")
}
