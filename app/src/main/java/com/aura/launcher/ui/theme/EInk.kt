package com.aura.launcher.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.launch

/*
 * Papel: the launcher as an e-ink page.
 *
 * Not a colour scheme with a serif on top. What makes a Kindle read as paper
 * is everything it does not have: no colour, no glow, no shadow. A tap darkens
 * what was touched and lets go the same way. Motion stays as smooth as on the
 * other themes: the drawer, the alphabet and the gesture veil still glide. This file is those rules;
 * the palette is [PaperAura].
 */

/**
 * A touch on paper: what is under the finger darkens while it is held, and
 * clears when it lifts. No ripple — a ripple is an animation, and a panel that
 * cannot animate would draw it as a smear.
 */
object PaperPress : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PaperPressNode(interactionSource)

    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = 0x50415045 // "PAPE"
}

private class PaperPressNode(
    private val source: InteractionSource,
) : Modifier.Node(), DrawModifierNode {
    private var pressed = 0

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> pressed++
                    is PressInteraction.Release, is PressInteraction.Cancel ->
                        pressed = (pressed - 1).coerceAtLeast(0)
                    else -> return@collect
                }
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (pressed > 0) drawRect(PAPER_INK.copy(alpha = 0.14f))
    }
}

/** Colour out of a picture: the wallpaper and album art, printed in greys. */
val PaperGrayscale: ColorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/**
 * The type of a book page.
 *
 * The phone's own serif (Noto Serif on most Android phones), which is the
 * nearest thing on the device to what a reader uses. And no Light weights:
 * hairline strokes are what e-ink renders worst, so anything that asked for
 * light is set at regular.
 */
fun paperTypography(base: Typography): Typography {
    fun TextStyle.onPaper(): TextStyle = copy(
        fontFamily = FontFamily.Serif,
        fontWeight = when (fontWeight) {
            FontWeight.Thin, FontWeight.ExtraLight, FontWeight.Light -> FontWeight.Normal
            else -> fontWeight
        },
    )
    return base.copy(
        displayLarge = base.displayLarge.onPaper(),
        displayMedium = base.displayMedium.onPaper(),
        displaySmall = base.displaySmall.onPaper(),
        headlineLarge = base.headlineLarge.onPaper(),
        headlineMedium = base.headlineMedium.onPaper(),
        headlineSmall = base.headlineSmall.onPaper(),
        titleLarge = base.titleLarge.onPaper(),
        titleMedium = base.titleMedium.onPaper(),
        titleSmall = base.titleSmall.onPaper(),
        bodyLarge = base.bodyLarge.onPaper(),
        bodyMedium = base.bodyMedium.onPaper(),
        bodySmall = base.bodySmall.onPaper(),
        labelLarge = base.labelLarge.onPaper(),
        labelMedium = base.labelMedium.onPaper(),
        labelSmall = base.labelSmall.onPaper(),
    )
}


private val PAPER_INK = Color(0xFF2B241C)

/**
 * The sheet itself, laid over the whole launcher.
 *
 * Over, not under: on a page the ink sits in the paper's tooth, so the grain
 * runs through the letters as well as between them, and every card, sheet and
 * list is visibly the same piece of paper rather than a flat colour with a
 * texture painted behind it. Multiplied, so it only ever darkens. Three
 * layers: a fine tooth with faint fibres; a slow cloudiness, stretched so
 * large and turned at an angle that it never visibly repeats; and a
 * lamp-light falloff towards the edges. Draws and nothing else: touches go
 * straight through.
 */
@Composable
fun PaperTexture(modifier: Modifier = Modifier) {
    if (!Aura.colors.eInk) return
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val layers = remember(density) {
        // A tooth made for a 2x screen, kept the same size on paper at any
        // density: on a 3.5x phone one texel per pixel is too fine to see.
        val toothScale = (density / 2f).coerceAtLeast(1f)
        val tooth = tiled(toothTile) { setScale(toothScale, toothScale) }
        val cloud = tiled(cloudTile) {
            setScale(density * 7f, density * 7f)
            postRotate(17f)
        }
        tooth to cloud
    }
    Canvas(modifier.fillMaxSize()) {
        val multiply = androidx.compose.ui.graphics.BlendMode.Multiply
        drawRect(layers.second, blendMode = multiply)
        drawRect(layers.first, blendMode = multiply)
        drawRect(
            androidx.compose.ui.graphics.Brush.radialGradient(
                colors = listOf(Color.Transparent, Color.Transparent, Color(0x266B5233)),
                center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.42f),
                radius = maxOf(size.width, size.height) * 0.80f,
            ),
            blendMode = multiply,
        )
    }
}

private fun tiled(
    tile: androidx.compose.ui.graphics.ImageBitmap,
    matrix: android.graphics.Matrix.() -> Unit,
): androidx.compose.ui.graphics.ShaderBrush =
    androidx.compose.ui.graphics.ImageShader(
        tile,
        androidx.compose.ui.graphics.TileMode.Repeated,
        androidx.compose.ui.graphics.TileMode.Repeated,
    ).apply { setLocalMatrix(android.graphics.Matrix().apply(matrix)) }
        .let { androidx.compose.ui.graphics.ShaderBrush(it) }

/** A darkening map (0 = untouched paper) printed in warm greys: browner as it darkens. */
private fun paperBitmap(n: Int, dark: FloatArray): androidx.compose.ui.graphics.ImageBitmap {
    val pixels = IntArray(n * n) { i ->
        val d = dark[i].coerceIn(0f, 0.6f)
        val r = (255f * (1f - d * 0.80f)).toInt()
        val g = (255f * (1f - d * 0.95f)).toInt()
        val b = (255f * (1f - d * 1.20f)).toInt().coerceAtLeast(0)
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    return android.graphics.Bitmap.createBitmap(pixels, n, n, android.graphics.Bitmap.Config.ARGB_8888)
        .asImageBitmap()
}

/**
 * The tooth: fine grain and fibres, even all over, nothing that catches the
 * eye on its own — anything that did would show the tile repeating.
 */
private val toothTile: androidx.compose.ui.graphics.ImageBitmap by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
    val n = 512
    val rnd = java.util.Random(0x50415045)
    val dark = FloatArray(n * n)
    fun at(x: Int, y: Int) = Math.floorMod(y, n) * n + Math.floorMod(x, n)

    // Two samples averaged: softer than white noise, closer to pulp.
    for (i in dark.indices) dark[i] = (rnd.nextFloat() + rnd.nextFloat()) * 0.5f * 0.065f

    // Fibres: many, short, faint, lying every which way.
    repeat(520) {
        var x = rnd.nextFloat() * n
        var y = rnd.nextFloat() * n
        var angle = rnd.nextFloat() * (2f * Math.PI.toFloat())
        val bend = (rnd.nextFloat() - 0.5f) * 0.16f
        val length = 5 + rnd.nextInt(24)
        val strength = 0.010f + rnd.nextFloat() * rnd.nextFloat() * 0.035f
        repeat(length) {
            dark[at(x.toInt(), y.toInt())] += strength
            x += kotlin.math.cos(angle)
            y += kotlin.math.sin(angle)
            angle += bend
        }
    }
    paperBitmap(n, dark)
}

/**
 * The cloudiness: pulp is never perfectly even. Small on purpose — it is drawn
 * stretched many times over and filtered smooth, so its period is far larger
 * than a screen.
 */
private val cloudTile: androidx.compose.ui.graphics.ImageBitmap by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
    val n = 96
    val rnd = java.util.Random(0x434C4F55)
    val dark = FloatArray(n * n)
    fun smooth(t: Float) = t * t * (3f - 2f * t)
    fun cloud(cells: Int, amount: Float) {
        val g = FloatArray(cells * cells) { rnd.nextFloat() }
        fun v(cx: Int, cy: Int) = g[(cy % cells) * cells + (cx % cells)]
        for (y in 0 until n) for (x in 0 until n) {
            val fx = x.toFloat() * cells / n
            val fy = y.toFloat() * cells / n
            val x0 = fx.toInt()
            val y0 = fy.toInt()
            val tx = smooth(fx - x0)
            val ty = smooth(fy - y0)
            val top = v(x0, y0) + (v(x0 + 1, y0) - v(x0, y0)) * tx
            val bottom = v(x0, y0 + 1) + (v(x0 + 1, y0 + 1) - v(x0, y0 + 1)) * tx
            dark[y * n + x] += amount * (top + (bottom - top) * ty)
        }
    }
    cloud(4, 0.045f)
    cloud(12, 0.025f)
    paperBitmap(n, dark)
}
