package com.forgebuild.everbrowse.core

import kotlin.math.roundToInt

/** Page scale: a smaller scale lays the page out in a wider viewport, so everything shrinks together. */
object Viewport {
    fun clamp(percent: Int) = percent.coerceIn(50, 200)

    /** Layout width in CSS pixels. [device] is the screen width; desktop pages start from 1280. */
    fun width(device: Int, percent: Int, desktop: Boolean): Int =
        ((if (desktop) 1280 else device) * 100.0 / clamp(percent)).roundToInt()

    /** Script for document start, or null when the page should be left alone. */
    fun script(device: Int, percent: Int, desktop: Boolean): String? {
        if (clamp(percent) == 100 && !desktop) return null
        val width = width(device, percent, desktop)
        val initial = device.toDouble() / width
        return """
        (function () {
          if (window !== window.top) return;
          var want = 'width=$width, initial-scale=$initial';
          function apply() {
            var head = document.head || document.documentElement;
            if (!head) return;
            var all = document.querySelectorAll('meta[name=viewport]');
            if (!all.length) {
              var m = document.createElement('meta'); m.name = 'viewport'; m.content = want; head.appendChild(m); return;
            }
            all.forEach(function (m) { if (m.content !== want) m.content = want; });
          }
          new MutationObserver(apply).observe(document, {childList: true, subtree: true});
          document.addEventListener('DOMContentLoaded', apply);
        })();
        """.trimIndent()
    }
}
