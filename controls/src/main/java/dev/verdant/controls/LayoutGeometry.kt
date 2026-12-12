package dev.verdant.controls

import com.movtery.layer_controller.data.ButtonPosition
import com.movtery.layer_controller.data.ButtonSize
import com.movtery.layer_controller.data.VisibilityType
import com.movtery.layer_controller.layout.ControlLayout

/**
 * Where a layout's buttons land on a screen, worked out the same way the layer controller draws
 * them (its `buttonSize` modifier and `widgetPosition`): a size in dp or as a share of the screen's
 * width or height, and a position as a share of the space left beside the button. Pure, so the unit
 * tests and the emulator check use the same numbers.
 */
object LayoutGeometry {
    /** One widget's box in pixels. [visibility] combines the widget's and its layer's. */
    data class Box(
        val id: String,
        val label: String,
        val layer: String,
        val visibility: VisibilityType,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val width get() = right - left
        val height get() = bottom - top
        override fun toString() = "$label[$layer] ${left.toInt()},${top.toInt()} ${width.toInt()}x${height.toInt()}"
    }

    /**
     * The boxes of every widget in [layout] on a [width]×[height] px screen at [density] px per dp.
     * Hidden layers are left out unless [includeHidden]. Widgets sized to their content
     * (wrap_content) have no fixed size and are left out.
     */
    fun boxes(layout: ControlLayout, width: Int, height: Int, density: Float, includeHidden: Boolean = false): List<Box> {
        val out = ArrayList<Box>()
        for (layer in layout.layers) {
            if (layer.hide && !includeHidden) continue
            fun add(id: String, label: String, vis: VisibilityType, pos: ButtonPosition, size: ButtonSize) {
                val (w, h) = sizePx(size, width, height, density) ?: return
                val x = (width - w) * pos.xPercentage()
                val y = (height - h) * pos.yPercentage()
                out += Box(id, label, layer.name, combine(layer.visibilityType, vis) ?: return, x, y, x + w, y + h)
            }
            layer.normalButtons.forEach { add(it.uuid, it.text.default, it.visibilityType, it.position, it.buttonSize) }
            layer.textBoxes.forEach { add(it.uuid, it.text.default, it.visibilityType, it.position, it.buttonSize) }
            layer.joystickButtons.forEach { add(it.uuid, "joystick", it.visibilityType, it.position, it.toButtonSize()) }
        }
        return out
    }

    /** Width and height in px, or null for wrap_content. */
    fun sizePx(size: ButtonSize, width: Int, height: Int, density: Float): Pair<Float, Float>? = when (size.type) {
        ButtonSize.Type.Dp -> size.widthDp * density to size.heightDp * density
        ButtonSize.Type.Percentage -> {
            fun ref(r: ButtonSize.Reference) = if (r == ButtonSize.Reference.ScreenWidth) width.toFloat() else height.toFloat()
            ref(size.widthReference) * size.widthPercentage / 10000f to ref(size.heightReference) * size.heightPercentage / 10000f
        }
        ButtonSize.Type.WrapContent -> null
    }

    /** A widget is shown only when both it and its layer are; null when that never happens. */
    fun combine(a: VisibilityType, b: VisibilityType): VisibilityType? = when {
        a == VisibilityType.ALWAYS -> b
        b == VisibilityType.ALWAYS || a == b -> a
        else -> null
    }

    /** Can [a] and [b] be on screen at the same time (in game, in a menu, or both)? */
    fun together(a: Box, b: Box) = combine(a.visibility, b.visibility) != null

    /** Pairs of boxes shown together that cover a shared area (touching edges is fine). */
    fun overlaps(boxes: List<Box>, tolerancePx: Float = 0.5f): List<Pair<Box, Box>> {
        val out = ArrayList<Pair<Box, Box>>()
        for (i in boxes.indices) for (j in i + 1 until boxes.size) {
            val a = boxes[i]; val b = boxes[j]
            if (!together(a, b)) continue
            val dx = minOf(a.right, b.right) - maxOf(a.left, b.left)
            val dy = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
            if (dx > tolerancePx && dy > tolerancePx) out += a to b
        }
        return out
    }

    /** Boxes that reach outside the screen. */
    fun offScreen(boxes: List<Box>, width: Int, height: Int, tolerancePx: Float = 0.5f) =
        boxes.filter { it.left < -tolerancePx || it.top < -tolerancePx || it.right > width + tolerancePx || it.bottom > height + tolerancePx }
}
