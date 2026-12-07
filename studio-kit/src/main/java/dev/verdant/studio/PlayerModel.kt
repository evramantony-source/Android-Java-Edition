package dev.verdant.studio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The player model as textured boxes, and the maths that turns it into flat-coloured screen quads,
 * one per texture pixel, sorted back to front. World units are texture pixels, y up, feet at y=0,
 * the player faces +z (toward the viewer at the default angle).
 */
object PlayerModel {
    /** A rotation in degrees about one axis, applied about the part's pivot. */
    data class Rot(val axis: Char, val degrees: Float)

    data class Part(
        val box: TexBox,
        /** 0 = skin texture, 1 = cape texture. */
        val texture: Int,
        val minX: Float, val minY: Float, val minZ: Float,
        val inflate: Float = 0f,
        val pivot: Triple<Float, Float, Float> = Triple(0f, 0f, 0f),
        /** Walk swing: +1 / −1 swing in opposite phases, 0 = no swing. */
        val swing: Int = 0,
        val rotations: List<Rot> = emptyList(),
        val mirrorX: Boolean = false,
    )

    enum class Extra { NONE, CAPE, ELYTRA }

    fun parts(slim: Boolean, extra: Extra = Extra.NONE): List<Part> {
        val l = TextureLayout.skin(slim)
        val a = if (slim) 3f else 4f
        val list = mutableListOf<Part>()
        fun both(base: String, over: String, x: Float, y: Float, z: Float, inflate: Float, pivot: Triple<Float, Float, Float>, swing: Int) {
            list += Part(l.box(base), 0, x, y, z, 0f, pivot, swing)
            list += Part(l.box(over), 0, x, y, z, inflate, pivot, swing)
        }
        both("head", "hat", -4f, 24f, -4f, 0.5f, Triple(0f, 24f, 0f), 0)
        both("body", "jacket", -4f, 12f, -2f, 0.25f, Triple(0f, 24f, 0f), 0)
        both("rightArm", "rightSleeve", -4f - a, 12f, -2f, 0.25f, Triple(-4f - a / 2, 22f, 0f), 1)
        both("leftArm", "leftSleeve", 4f, 12f, -2f, 0.25f, Triple(4f + a / 2, 22f, 0f), -1)
        both("rightLeg", "rightTrousers", -4f, 0f, -2f, 0.25f, Triple(-2f, 12f, 0f), -1)
        both("leftLeg", "leftTrousers", 0f, 0f, -2f, 0.25f, Triple(2f, 12f, 0f), 1)
        val cape = TextureLayout.CAPE
        when (extra) {
            Extra.CAPE -> list += Part(cape.box("cape"), 1, -5f, 8f, -3f, 0f, Triple(0f, 24f, -2.5f), 0, listOf(Rot('y', 180f), Rot('x', 10f)))
            Extra.ELYTRA -> {
                list += Part(cape.box("elytra"), 1, -5f, 4f, -4f, 0f, Triple(5f, 24f, -2f), 0, listOf(Rot('x', 15f), Rot('z', 15f)))
                list += Part(cape.box("elytra"), 1, -5f, 4f, -4f, 0f, Triple(-5f, 24f, -2f), 0, listOf(Rot('x', 15f), Rot('z', -15f)), mirrorX = true)
            }
            Extra.NONE -> Unit
        }
        return list
    }

    /** The cape (or elytra) on its own, for the cape editor's close-up. */
    fun capeOnly(elytra: Boolean): List<Part> = if (!elytra) listOf(Part(TextureLayout.CAPE.box("cape"), 1, -5f, 8f, -0.5f, 0f, Triple(0f, 16f, 0f), 0, listOf(Rot('y', 180f))))
    else listOf(
        Part(TextureLayout.CAPE.box("elytra"), 1, -10f, 6f, -1f, 0f, Triple(0f, 26f, 0f), 0, listOf(Rot('z', 10f))),
        Part(TextureLayout.CAPE.box("elytra"), 1, 0f, 6f, -1f, 0f, Triple(0f, 26f, 0f), 0, listOf(Rot('z', -10f)), mirrorX = true),
    )

    /** One texture pixel on screen. */
    class Quad(
        val xs: FloatArray, val ys: FloatArray, val depth: Float,
        val color: Int, val texture: Int, val tx: Int, val ty: Int, val overlay: Boolean,
        /** Transparent: not drawn, but can be hit when painting the overlay layer. */
        val hidden: Boolean,
    )

    class View(
        val yaw: Float = 25f, val pitch: Float = 10f, val zoom: Float = 1f,
        /** Walk/run animation phase in radians and swing size in degrees (0 = standing). */
        val phase: Float = 0f, val swing: Float = 0f,
        val showOverlay: Boolean = true,
        /** Keep transparent overlay pixels for hit-testing (painting the overlay layer). */
        val hitOverlay: Boolean = false,
        val center: Float = 16f,
    )

    private val NORMAL = mapOf(
        Face.TOP to floatArrayOf(0f, 1f, 0f), Face.BOTTOM to floatArrayOf(0f, -1f, 0f),
        Face.RIGHT to floatArrayOf(-1f, 0f, 0f), Face.LEFT to floatArrayOf(1f, 0f, 0f),
        Face.FRONT to floatArrayOf(0f, 0f, 1f), Face.BACK to floatArrayOf(0f, 0f, -1f),
    )
    private val LIGHT = mapOf(Face.TOP to 1f, Face.FRONT to 0.92f, Face.BACK to 0.8f, Face.RIGHT to 0.78f, Face.LEFT to 0.86f, Face.BOTTOM to 0.6f)

    /** Builds the visible quads of [parts] for a [width]×[height] view, back to front. */
    fun project(parts: List<Part>, textures: List<PixelImage?>, view: View, width: Float, height: Float): List<Quad> {
        val scale = minOf(width, height) / 40f * view.zoom
        val cy = cos(Math.toRadians(view.yaw.toDouble())).toFloat(); val sy = sin(Math.toRadians(view.yaw.toDouble())).toFloat()
        val cp = cos(Math.toRadians(view.pitch.toDouble())).toFloat(); val sp = sin(Math.toRadians(view.pitch.toDouble())).toFloat()
        val out = ArrayList<Quad>(4096)
        val p = FloatArray(3)
        val sx = FloatArray(4); val syA = FloatArray(4); val sz = FloatArray(4)
        for (part in parts) {
            if (part.box.overlay && !view.showOverlay) continue
            val tex = textures.getOrNull(part.texture) ?: continue
            val b = part.box
            val rots = buildList {
                addAll(part.rotations)
                if (part.swing != 0 && view.swing != 0f) add(Rot('x', part.swing * view.swing * sin(view.phase)))
            }
            fun toWorld(lx: Float, ly: Float, lz: Float, dst: FloatArray) {
                val x = if (part.mirrorX) b.w - lx else lx
                dst[0] = part.minX - part.inflate + x * (b.w + 2 * part.inflate) / b.w
                dst[1] = part.minY - part.inflate + ly * (b.h + 2 * part.inflate) / b.h
                dst[2] = part.minZ - part.inflate + lz * (b.d + 2 * part.inflate) / b.d
                rotateAbout(dst, part.pivot, rots)
            }
            for (face in Face.entries) {
                // Cull faces turned away from the viewer.
                val n = NORMAL.getValue(face).copyOf().also { if (part.mirrorX) it[0] = -it[0] }
                rotateAbout(n, Triple(0f, 0f, 0f), rots)
                if (viewZ(n, cy, sy, cp, sp) <= 0.001f) continue
                val r = b.rect(face)
                val shade = LIGHT.getValue(face)
                for (fy in 0 until r.h) for (fx in 0 until r.w) {
                    val tx = r.x + fx; val ty = r.y + fy
                    if (!tex.inside(tx, ty)) continue
                    val c = tex[tx, ty]
                    val hidden = PixelImage.alpha(c) == 0
                    if (hidden && !(b.overlay && view.hitOverlay)) continue
                    corners(face, b, fx, fy) { i, lx, ly, lz ->
                        toWorld(lx, ly, lz, p)
                        // View: centre, yaw about y, then pitch about x.
                        val x0 = p[0]; val y0 = p[1] - view.center; val z0 = p[2]
                        val x1 = cy * x0 + sy * z0; val z1 = -sy * x0 + cy * z0
                        val y2 = cp * y0 - sp * z1; val z2 = sp * y0 + cp * z1
                        val f = 90f / (90f - z2) // mild perspective
                        sx[i] = width / 2 + x1 * scale * f
                        syA[i] = height / 2 - y2 * scale * f
                        sz[i] = z2
                    }
                    val col = if (hidden) 0 else shadeColor(c, shade)
                    out += Quad(sx.copyOf(), syA.copyOf(), (sz[0] + sz[1] + sz[2] + sz[3]) / 4, col, part.texture, tx, ty, b.overlay, hidden)
                }
            }
        }
        out.sortBy { it.depth }
        return out
    }

    private fun viewZ(n: FloatArray, cy: Float, sy: Float, cp: Float, sp: Float): Float {
        val z1 = -sy * n[0] + cy * n[2]
        return sp * n[1] + cp * z1
    }

    /** The front-most quad under screen point ([x],[y]), honouring [overlay] (null = any layer). */
    fun hit(quads: List<Quad>, x: Float, y: Float, overlay: Boolean? = null): Quad? {
        for (i in quads.indices.reversed()) {
            val q = quads[i]
            if (overlay != null && q.overlay != overlay) continue
            if (q.hidden && overlay != true) continue
            if (inside(q, x, y)) return q
        }
        return null
    }

    private fun inside(q: Quad, x: Float, y: Float): Boolean {
        var pos = false; var neg = false
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val cross = (q.xs[j] - q.xs[i]) * (y - q.ys[i]) - (q.ys[j] - q.ys[i]) * (x - q.xs[i])
            if (cross > 0) pos = true else if (cross < 0) neg = true
            if (pos && neg) return false
        }
        return true
    }

    /** The four corners of texel ([fx],[fy]) of [face], in box-local coordinates (see [TexBox]). */
    private inline fun corners(face: Face, b: TexBox, fx: Int, fy: Int, out: (Int, Float, Float, Float) -> Unit) {
        val w = b.w.toFloat(); val h = b.h.toFloat(); val d = b.d.toFloat()
        val y0 = h - fy; val y1 = h - fy - 1
        when (face) {
            Face.FRONT -> { out(0, fx.toFloat(), y0, d); out(1, fx + 1f, y0, d); out(2, fx + 1f, y1, d); out(3, fx.toFloat(), y1, d) }
            Face.BACK -> { out(0, w - fx, y0, 0f); out(1, w - fx - 1, y0, 0f); out(2, w - fx - 1, y1, 0f); out(3, w - fx, y1, 0f) }
            Face.RIGHT -> { out(0, 0f, y0, fx.toFloat()); out(1, 0f, y0, fx + 1f); out(2, 0f, y1, fx + 1f); out(3, 0f, y1, fx.toFloat()) }
            Face.LEFT -> { out(0, w, y0, d - fx); out(1, w, y0, d - fx - 1); out(2, w, y1, d - fx - 1); out(3, w, y1, d - fx) }
            Face.TOP -> { out(0, fx.toFloat(), h, fy.toFloat()); out(1, fx + 1f, h, fy.toFloat()); out(2, fx + 1f, h, fy + 1f); out(3, fx.toFloat(), h, fy + 1f) }
            Face.BOTTOM -> { out(0, fx.toFloat(), 0f, fy.toFloat()); out(1, fx + 1f, 0f, fy.toFloat()); out(2, fx + 1f, 0f, fy + 1f); out(3, fx.toFloat(), 0f, fy + 1f) }
        }
    }

    private fun rotateAbout(p: FloatArray, pivot: Triple<Float, Float, Float>, rots: List<Rot>) {
        if (rots.isEmpty()) return
        var x = p[0] - pivot.first; var y = p[1] - pivot.second; var z = p[2] - pivot.third
        for (r in rots) {
            val rad = r.degrees * PI.toFloat() / 180f
            val c = cos(rad); val s = sin(rad)
            when (r.axis) {
                'x' -> { val ny = c * y - s * z; val nz = s * y + c * z; y = ny; z = nz }
                'y' -> { val nx = c * x + s * z; val nz = -s * x + c * z; x = nx; z = nz }
                else -> { val nx = c * x - s * y; val ny = s * x + c * y; x = nx; y = ny }
            }
        }
        p[0] = x + pivot.first; p[1] = y + pivot.second; p[2] = z + pivot.third
    }

    private fun shadeColor(c: Int, f: Float): Int =
        PixelImage.argb(PixelImage.alpha(c), (PixelImage.red(c) * f).toInt(), (PixelImage.green(c) * f).toInt(), (PixelImage.blue(c) * f).toInt())
}
