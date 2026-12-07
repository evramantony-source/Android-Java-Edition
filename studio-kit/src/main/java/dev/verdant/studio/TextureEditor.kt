package dev.verdant.studio

enum class Tool { PENCIL, ERASER, FILL, PICKER }

/** Which layer of a skin the tools change. Textures without layers (capes, packs) always use BASE. */
enum class Layer { BASE, OVERLAY }

/**
 * Edits one texture: pencil, eraser, flood fill, colour picker, left-right mirror, undo and redo.
 *
 * With a [layout] (skins, capes) only pixels on the model can be painted, the active [layer] limits
 * which boxes change, mirror uses the model's left and right sides, and fill stays inside one face.
 * Without a layout (resource pack textures) every pixel can be painted, mirror flips across the
 * middle of [frame], and fill stays inside [frame] (one animation frame).
 */
class TextureEditor(image: PixelImage, var layout: TextureLayout? = null, private val maxUndo: Int = 100) {
    var image: PixelImage = image
        private set
    var tool = Tool.PENCIL
    var layer = Layer.BASE
    var mirror = false
    var color: Int = 0xFF3C8527.toInt()
        set(value) { field = value; remember(value) }
    /** The part of the image being edited (an animation frame); null = all of it. */
    var frame: TexRect? = null
    /** Recently used colours, newest first. */
    val recent = ArrayDeque<Int>()
    /** Bumped on every change, so a UI can redraw. */
    var revision = 0
        private set

    private val undo = ArrayDeque<IntArray>()
    private val redo = ArrayDeque<IntArray>()
    private var inStroke = false

    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    /** Replaces the whole image (import, template, randomize) as one undoable step. */
    fun replace(next: PixelImage) {
        require(next.width == image.width && next.height == image.height) { "Image size must stay ${image.width}×${image.height}" }
        snapshot()
        next.pixels.copyInto(image.pixels)
        changed()
    }

    /** Swaps in an image of another size (a resource pack texture); clears undo. */
    fun load(next: PixelImage, layout: TextureLayout? = null) {
        image = next; this.layout = layout; frame = null; undo.clear(); redo.clear(); changed()
    }

    fun beginStroke() { if (!inStroke) { snapshot(); inStroke = true } }
    fun endStroke() { inStroke = false }

    /**
     * Uses the current tool at texture pixel ([x],[y]). Pencil and eraser can be dragged between
     * [beginStroke] and [endStroke] (one undo step); fill and picker act once. Returns true when
     * the image changed.
     */
    fun apply(x: Int, y: Int): Boolean {
        if (!image.inside(x, y) || !editable(x, y)) return false
        return when (tool) {
            Tool.PICKER -> { val c = image[x, y]; if (PixelImage.alpha(c) > 0) color = c; false }
            Tool.PENCIL -> paint(x, y, color)
            Tool.ERASER -> paint(x, y, PixelImage.TRANSPARENT)
            Tool.FILL -> {
                val single = !inStroke
                if (single) snapshot()
                val done = fill(x, y, color) or (if (mirror) mirrorOf(x, y)?.let { (mx, my) -> fill(mx, my, color) } ?: false else false)
                if (single && !done) undo.removeLast()
                if (done) changed()
                done
            }
        }
    }

    fun undo() { val s = undo.removeLastOrNull() ?: return; redo.addLast(image.pixels.copyOf()); s.copyInto(image.pixels); changed() }
    fun redo() { val s = redo.removeLastOrNull() ?: return; undo.addLast(image.pixels.copyOf()); s.copyInto(image.pixels); changed() }

    /** Whether the active layer may change pixel ([x],[y]). */
    fun editable(x: Int, y: Int): Boolean {
        frame?.let { if ((x to y) !in it) return false }
        val l = layout ?: return true
        val t = l.texelAt(x, y) ?: return false
        return t.box.overlay == (layer == Layer.OVERLAY)
    }

    private fun paint(x: Int, y: Int, c: Int): Boolean {
        val single = !inStroke
        if (single) snapshot()
        var done = set(x, y, c)
        if (mirror) mirrorOf(x, y)?.let { (mx, my) -> done = set(mx, my, c) or done }
        if (single && !done) undo.removeLast()
        if (done) changed()
        return done
    }

    private fun set(x: Int, y: Int, c: Int): Boolean {
        if (!image.inside(x, y) || !editable(x, y) || image[x, y] == c) return false
        image[x, y] = c; return true
    }

    private fun mirrorOf(x: Int, y: Int): Pair<Int, Int>? {
        layout?.let { return it.mirror(x, y) }
        val f = frame ?: TexRect(0, 0, image.width, image.height)
        return (f.x + f.w - 1 - (x - f.x)) to y
    }

    /** Fills the 4-connected area of the start colour, inside one face (layout) or [frame]. */
    private fun fill(x: Int, y: Int, c: Int): Boolean {
        val bounds = layout?.faceRect(x, y) ?: frame ?: TexRect(0, 0, image.width, image.height)
        val target = image[x, y]
        if (target == c) return false
        val stack = ArrayDeque<Int>().apply { addLast(y * image.width + x) }
        var changedAny = false
        while (stack.isNotEmpty()) {
            val i = stack.removeLast()
            val px = i % image.width; val py = i / image.width
            if ((px to py) !in bounds || image.pixels[i] != target || !editable(px, py)) continue
            image.pixels[i] = c; changedAny = true
            if (px > 0) stack.addLast(i - 1)
            if (px < image.width - 1) stack.addLast(i + 1)
            if (py > 0) stack.addLast(i - image.width)
            if (py < image.height - 1) stack.addLast(i + image.width)
        }
        return changedAny
    }

    private fun snapshot() {
        undo.addLast(image.pixels.copyOf())
        while (undo.size > maxUndo) undo.removeFirst()
        redo.clear()
    }

    private fun remember(c: Int) {
        recent.remove(c); recent.addFirst(c)
        while (recent.size > 16) recent.removeLast()
    }

    private fun changed() { revision++ }

    companion object {
        /** A starting palette: skin tones, hair, clothes and greys. */
        val PALETTE: List<Int> = listOf(
            0xFFFFDBAC, 0xFFF1C27D, 0xFFE0AC69, 0xFFC68642, 0xFF8D5524, 0xFF5C3A21,
            0xFF2B1B0E, 0xFF6B4226, 0xFFB5651D, 0xFFE6BE8A, 0xFFF5F5DC, 0xFFFF6F00,
            0xFFD32F2F, 0xFFC2185B, 0xFF7B1FA2, 0xFF303F9F, 0xFF1976D2, 0xFF0097A7,
            0xFF388E3C, 0xFF3C8527, 0xFFAFB42B, 0xFFFBC02D, 0xFFFFFFFF, 0xFFBDBDBD,
            0xFF757575, 0xFF424242, 0xFF212121, 0xFF000000,
        ).map { it.toInt() }
    }
}
