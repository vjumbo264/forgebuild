package com.forgebuild.everbrowse

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.forgebuild.everbrowse.core.download.Category

/** Material Symbols shapes the engine icon set does not include. */
object Glyphs {
    private fun icon(path: String) = ImageVector.Builder("g", 24.dp, 24.dp, 24f, 24f)
        .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black)).build()

    val More = icon("M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z")
    val Minus = icon("M19,13H5v-2h14v2z")
    val Sort = icon("M3,18h6v-2H3v2zM3,6v2h18V6H3zM3,13h12v-2H3v2z")
    val Pause = icon("M6,19h4V5H6v14zM14,5v14h4V5h-4z")
    val Play = icon("M8,5v14l11,-7z")
    val Edit = icon("M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25zM20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.83,1.83 3.75,3.75 1.83,-1.83z")
    val Share = icon("M18,16c-0.8,0 -1.4,0.3 -2,0.8L8.9,12.7c0.1,-0.5 0.1,-0.9 0,-1.4L16,7.2c0.5,0.5 1.2,0.8 2,0.8 1.7,0 3,-1.3 3,-3s-1.3,-3 -3,-3 -3,1.3 -3,3v0.7L8,9.8C7.5,9.3 6.8,9 6,9c-1.7,0 -3,1.3 -3,3s1.3,3 3,3c0.8,0 1.5,-0.3 2,-0.8l7.1,4.2v0.6c0,1.6 1.3,2.9 2.9,2.9s2.9,-1.3 2.9,-2.9 -1.3,-3 -2.9,-3z")
    val Copy = icon("M16,1H4c-1.1,0 -2,0.9 -2,2v14h2V3h12V1zM19,5H8c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2zM19,21H8V7h11v14z")
    val Picture get() = Image
    private val Image = icon("M21,19V5c0,-1.1 -0.9,-2 -2,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2zM8.5,13.5l2.5,3L14.5,12l4.5,6H5l3.5,-4.5z")
    private val Movie = icon("M18,4l2,4h-3l-2,-4h-2l2,4h-3l-2,-4H8l2,4H7L5,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V4h-4z")
    private val Music = icon("M12,3v10.55c-0.6,-0.34 -1.3,-0.55 -2,-0.55 -2.2,0 -4,1.8 -4,4s1.8,4 4,4 4,-1.8 4,-4V7h4V3h-6z")
    private val Document = icon("M14,2H6c-1.1,0 -2,0.9 -2,2v16c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V8l-6,-6zM16,18H8v-2h8v2zM16,14H8v-2h8v2zM13,9V3.5L18.5,9H13z")
    private val Archive = icon("M20,6h-8l-2,-2H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2zM18,12h-2v2h2v2h-2v2h-2v-2h2v-2h-2v-2h2v-2h-2V8h2v2h2v2z")
    private val App = icon("M6,18c0,0.55 0.45,1 1,1h1v3h3v-3h2v3h3v-3h1c0.55,0 1,-0.45 1,-1V8H6v10zM2,9h3v8H2zM19,9h3v8h-3zM15.5,2.2l1.3,-1.3 -0.7,-0.7 -1.5,1.5C13.9,1.3 13,1 12,1s-1.9,0.3 -2.7,0.6L7.9,0.2l-0.7,0.7 1.3,1.3C7,3.3 6,5 6,7h12c0,-2 -1,-3.7 -2.5,-4.8z")
    private val File = icon("M6,2c-1.1,0 -2,0.9 -2,2v16c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V8l-6,-6H6zM13,9V3.5L18.5,9H13z")

    fun of(category: Category) = when (category) {
        Category.COMPRESSED -> Archive
        Category.DOCUMENTS -> Document
        Category.MUSIC -> Music
        Category.VIDEO -> Movie
        Category.IMAGES -> Image
        Category.PROGRAMS -> App
        Category.OTHER -> File
    }
}
