package com.forgebuild.everbrowse.core

/**
 * Computes bottom bar visibility and exact bottom padding so web content ends
 * precisely at the keyboard top while the IME is visible (no covered strip, no blank gap).
 */
object InsetsLayout {
    data class BottomChrome(
        val showBottomBar: Boolean,
        val bottomPaddingPx: Int,
    )

    fun compute(
        imeBottomPx: Int,
        navBarBottomPx: Int,
        editingAddress: Boolean,
        fullscreen: Boolean,
    ): BottomChrome {
        val ime = imeBottomPx.coerceAtLeast(0)
        val nav = navBarBottomPx.coerceAtLeast(0)
        return when {
            fullscreen -> BottomChrome(showBottomBar = false, bottomPaddingPx = ime)
            ime > 0 -> BottomChrome(showBottomBar = false, bottomPaddingPx = ime)
            editingAddress -> BottomChrome(showBottomBar = false, bottomPaddingPx = nav)
            else -> BottomChrome(showBottomBar = true, bottomPaddingPx = 0)
        }
    }

    /** Bottom inset for full-screen secondary sheets (never double-adds navBar + IME). */
    fun sheetBottomPaddingPx(imeBottomPx: Int, navBarBottomPx: Int): Int =
        maxOf(imeBottomPx.coerceAtLeast(0), navBarBottomPx.coerceAtLeast(0))
}
