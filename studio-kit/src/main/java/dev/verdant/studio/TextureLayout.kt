package dev.verdant.studio

/** The six faces of a box, in the order Minecraft lays them out in a texture. */
enum class Face { TOP, BOTTOM, RIGHT, FRONT, LEFT, BACK }

/** A rectangle in texture pixels. */
data class TexRect(val x: Int, val y: Int, val w: Int, val h: Int) {
    operator fun contains(p: Pair<Int, Int>) = p.first in x until x + w && p.second in y until y + h
}

/**
 * One textured box of a model, as Minecraft maps it: the box is [w] wide (x), [h] tall (y) and [d]
 * deep (z), and its texture starts at ([u],[v]). In the texture, the row at v+d holds the right
 * side, front, left side and back; the top and bottom sit above the front and left side.
 *
 * Face orientation (checked against Minecraft's model code): front and top/bottom run from the
 * model's right (x−) to its left (x+); back runs left to right; the right side runs back to front
 * and the left side front to back; top and bottom run from the back (top edge) to the front.
 */
data class TexBox(
    val id: String,
    val u: Int, val v: Int,
    val w: Int, val h: Int, val d: Int,
    /** Second layer (hat, jacket, sleeves, trousers): drawn slightly larger, may be transparent. */
    val overlay: Boolean = false,
    /** The box that mirrors this one left-right (left arm for right arm); null = itself. */
    val mirror: String? = null,
) {
    fun rect(f: Face): TexRect = when (f) {
        Face.TOP -> TexRect(u + d, v, w, d)
        Face.BOTTOM -> TexRect(u + d + w, v, w, d)
        Face.RIGHT -> TexRect(u, v + d, d, h)
        Face.FRONT -> TexRect(u + d, v + d, w, h)
        Face.LEFT -> TexRect(u + d + w, v + d, d, h)
        Face.BACK -> TexRect(u + d + w + d, v + d, w, h)
    }
}

/** A texel located on a model: its box, face and position within the face. */
data class Texel(val box: TexBox, val face: Face, val fx: Int, val fy: Int) {
    val x get() = box.rect(face).x + fx
    val y get() = box.rect(face).y + fy
}

/** The boxes of one texture kind (player skin, cape) and the lookups the editor needs. */
class TextureLayout(val width: Int, val height: Int, val boxes: List<TexBox>) {
    private val byId = boxes.associateBy { it.id }
    private val owner = arrayOfNulls<Texel>(width * height).also { a ->
        for (b in boxes) for (f in Face.entries) {
            val r = b.rect(f)
            for (y in 0 until r.h) for (x in 0 until r.w) {
                val px = r.x + x; val py = r.y + y
                if (px in 0 until width && py in 0 until height) a[py * width + px] = Texel(b, f, x, y)
            }
        }
    }

    fun box(id: String) = byId.getValue(id)

    /** The texel at texture pixel ([x],[y]), or null for an unused pixel. */
    fun texelAt(x: Int, y: Int): Texel? = if (x in 0 until width && y in 0 until height) owner[y * width + x] else null

    /** The texel on the other side of the model's centre line: same face mirrored, left and right swapped. */
    fun mirror(t: Texel): Texel {
        val other = t.box.mirror?.let { byId[it] } ?: t.box
        val face = when (t.face) { Face.RIGHT -> Face.LEFT; Face.LEFT -> Face.RIGHT; else -> t.face }
        return Texel(other, face, t.box.rect(t.face).w - 1 - t.fx, t.fy)
    }

    /** Pixel position mirrored, or null when ([x],[y]) is on no box. */
    fun mirror(x: Int, y: Int): Pair<Int, Int>? = texelAt(x, y)?.let { mirror(it) }?.let { it.x to it.y }

    /** The face rectangle holding ([x],[y]). */
    fun faceRect(x: Int, y: Int): TexRect? = texelAt(x, y)?.let { it.box.rect(it.face) }

    companion object {
        /** A 64×64 player skin; [slim] = Alex-style 3-pixel arms. */
        fun skin(slim: Boolean): TextureLayout {
            val a = if (slim) 3 else 4
            return TextureLayout(64, 64, listOf(
                TexBox("head", 0, 0, 8, 8, 8),
                TexBox("hat", 32, 0, 8, 8, 8, overlay = true),
                TexBox("body", 16, 16, 8, 12, 4),
                TexBox("jacket", 16, 32, 8, 12, 4, overlay = true),
                TexBox("rightArm", 40, 16, a, 12, 4, mirror = "leftArm"),
                TexBox("leftArm", 32, 48, a, 12, 4, mirror = "rightArm"),
                TexBox("rightSleeve", 40, 32, a, 12, 4, overlay = true, mirror = "leftSleeve"),
                TexBox("leftSleeve", 48, 48, a, 12, 4, overlay = true, mirror = "rightSleeve"),
                TexBox("rightLeg", 0, 16, 4, 12, 4, mirror = "leftLeg"),
                TexBox("leftLeg", 16, 48, 4, 12, 4, mirror = "rightLeg"),
                TexBox("rightTrousers", 0, 32, 4, 12, 4, overlay = true, mirror = "leftTrousers"),
                TexBox("leftTrousers", 0, 48, 4, 12, 4, overlay = true, mirror = "rightTrousers"),
            ))
        }

        /** A 64×32 cape texture: the cape and the elytra wing (the other wing mirrors it in game). */
        val CAPE = TextureLayout(64, 32, listOf(
            TexBox("cape", 0, 0, 10, 16, 1),
            TexBox("elytra", 22, 0, 10, 20, 2),
        ))
    }
}
