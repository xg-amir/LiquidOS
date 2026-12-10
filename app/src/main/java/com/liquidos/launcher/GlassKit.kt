package com.liquidos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.HorizontalScrollView
import kotlin.math.abs
import kotlin.math.pow

/** A heavily blurred copy of the wallpaper, plus the window it is aligned to. */
class Backdrop(val bitmap: Bitmap, val root: View)

object GlassKit {
    /** Superellipse ("squircle") path; n = 5 closely matches Apple's continuous-corner icon shape. */
    fun superellipse(rect: RectF, n: Double = 5.0): Path {
        val p = Path()
        val cx = rect.centerX()
        val cy = rect.centerY()
        val a = rect.width() / 2f
        val b = rect.height() / 2f
        val e = 2.0 / n
        val steps = 100
        for (i in 0 until steps) {
            val t = 2.0 * Math.PI * i / steps
            val c = Math.cos(t)
            val s = Math.sin(t)
            val x = cx + a * (Math.signum(c) * abs(c).pow(e)).toFloat()
            val y = cy + b * (Math.signum(s) * abs(s).pow(e)).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        return p
    }

    /** Renders [src] centre-cropped to a small bitmap and blurs it. Cheap, and gives a convincing frosted backdrop. */
    fun buildBackdrop(src: Drawable, w: Int, h: Int): Bitmap {
        val bw = maxOf(w / 10, 16)
        val bh = maxOf(h / 10, 16)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(12, 16, 36))
        val old = Rect(src.bounds)
        var iw = src.intrinsicWidth
        var ih = src.intrinsicHeight
        if (iw <= 0 || ih <= 0) { iw = bw; ih = bh }
        val s = maxOf(bw / iw.toFloat(), bh / ih.toFloat())
        c.save()
        c.translate((bw - iw * s) / 2f, (bh - ih * s) / 2f)
        c.scale(s, s)
        src.setBounds(0, 0, iw, ih)
        src.draw(c)
        c.restore()
        src.setBounds(old)
        val px = IntArray(bw * bh)
        bmp.getPixels(px, 0, bw, 0, 0, bw, bh)
        repeat(3) { blur(px, bw, bh, 3) }
        bmp.setPixels(px, 0, bw, 0, 0, bw, bh)
        return bmp
    }

    private fun blur(px: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(px.size)
        blurAxis(px, tmp, w, h, r, true)
        blurAxis(tmp, px, w, h, r, false)
    }

    private fun blurAxis(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val step = if (horizontal) 1 else w
        val d = 2 * r + 1
        for (l in 0 until lines) {
            val start = if (horizontal) l * w else l
            var sr = 0
            var sg = 0
            var sb = 0
            for (k in -r..r) {
                val c = src[start + step * k.coerceIn(0, len - 1)]
                sr += (c shr 16) and 255
                sg += (c shr 8) and 255
                sb += c and 255
            }
            for (i in 0 until len) {
                dst[start + step * i] = (255 shl 24) or ((sr / d) shl 16) or ((sg / d) shl 8) or (sb / d)
                val a = src[start + step * (i + r + 1).coerceIn(0, len - 1)]
                val b = src[start + step * (i - r).coerceIn(0, len - 1)]
                sr += ((a shr 16) and 255) - ((b shr 16) and 255)
                sg += ((a shr 8) and 255) - ((b shr 8) and 255)
                sb += (a and 255) - (b and 255)
            }
        }
    }
}

/**
 * Liquid-glass surface. It samples a blurred copy of the wallpaper at the view's own screen position
 * (so the glass really looks frosted), adds a tint veil, a soft top reflection, a magnified "lens" rim that
 * approximates edge refraction, and a specular edge. There is deliberately no motion-reactive highlight
 * (iOS 27 removed those). [intensity] is the Clear (0) to Tinted (1) slider.
 */
class GlassDrawable(
    private val backdrop: Backdrop?,
    private val radius: Float,
    private val squircle: Boolean,
    private val intensity: Float,
    private val tint: IntArray,
    private val veil: Float,
    private val refract: Boolean,
    private val rim: Boolean,
    private val density: Float
) : Drawable() {
    private val path = Path()
    private val rect = RectF()
    private val built = Rect()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFilterBitmap = true
        style = Paint.Style.STROKE
        colorFilter = LightingColorFilter(0xFFFFFFFF.toInt(), 0x00202020)
    }
    private val m = Matrix()
    private val m2 = Matrix()
    private val loc = IntArray(2)
    private val rootLoc = IntArray(2)

    private fun buildPath() {
        rect.set(bounds)
        path.rewind()
        if (squircle) {
            path.set(GlassKit.superellipse(rect))
        } else {
            val r = minOf(radius, minOf(rect.width(), rect.height()) / 2f)
            path.addRoundRect(rect, r, r, Path.Direction.CW)
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        if (b != built) { buildPath(); built.set(b) }
        val save = canvas.save()
        canvas.clipPath(path)

        val bd = backdrop
        val v = callback as? View
        var sampled = false
        if (bd != null && v != null && bd.root.width > 0 && bd.root.height > 0) {
            v.getLocationInWindow(loc)
            bd.root.getLocationInWindow(rootLoc)
            m.reset()
            m.postScale(bd.root.width.toFloat() / bd.bitmap.width, bd.root.height.toFloat() / bd.bitmap.height)
            m.postTranslate((rootLoc[0] - loc[0]).toFloat(), (rootLoc[1] - loc[1]).toFloat())
            val shader = BitmapShader(bd.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            shader.setLocalMatrix(m)
            paint.style = Paint.Style.FILL
            paint.shader = shader
            paint.alpha = (255 * (0.40f + 0.60f * intensity)).toInt()
            canvas.drawRect(rect, paint)
            paint.shader = null
            paint.alpha = 255
            sampled = true
        }

        // Tint veil: the Clear <-> Tinted slider scales how milky the glass is.
        val veilAlpha = (veil * (0.5f + 1.0f * intensity) + if (sampled) 0f else 0.10f).coerceIn(0.03f, 0.72f)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb((veilAlpha * 255).toInt(), tint[0], tint[1], tint[2])
        canvas.drawRect(rect, paint)

        if (refract) {
            paint.shader = LinearGradient(
                0f, rect.top, 0f, rect.bottom,
                intArrayOf(Color.argb(78, 255, 255, 255), Color.argb(14, 255, 255, 255), Color.TRANSPARENT, Color.argb(34, 4, 8, 22)),
                floatArrayOf(0f, 0.30f, 0.62f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect, paint)
            paint.shader = null
            if (sampled && bd != null) {
                // Lens rim: re-sample the backdrop slightly magnified near the edge to fake refraction.
                val ringW = minOf(minOf(rect.width(), rect.height()) * 0.18f, 13f * density)
                m2.set(m)
                m2.postScale(1.14f, 1.14f, rect.centerX(), rect.centerY())
                val sh = BitmapShader(bd.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                sh.setLocalMatrix(m2)
                ring.shader = sh
                ring.strokeWidth = ringW * 2f
                ring.alpha = 205
                canvas.drawPath(path, ring)
                ring.shader = null
            }
        }
        canvas.restoreToCount(save)

        if (rim) {
            paint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(Color.argb(210, 255, 255, 255), Color.argb(34, 255, 255, 255), Color.argb(120, 255, 255, 255)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
            )
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.2f * density
            canvas.drawPath(path, paint)
            paint.shader = null
            paint.style = Paint.Style.FILL
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** App icon rendered into an iOS-style squircle. [style]: 0 default, 1 clear glass, 2 dark. */
class IconDrawable(
    private val src: Drawable,
    private val style: Int,
    backdrop: Backdrop?,
    private val density: Float
) : Drawable() {
    private val path = Path()
    private val rect = RectF()
    private val built = Rect()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val layer = Rect()
    private val tile = GlassDrawable(backdrop, 0f, true, 0.55f, intArrayOf(232, 240, 255), 0.20f, true, true, density)
    private val mono = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
        0.165f, 0.325f, 0.06f, 0f, 150f,
        0.165f, 0.325f, 0.06f, 0f, 150f,
        0.165f, 0.325f, 0.06f, 0f, 150f,
        0f, 0f, 0f, 1f, 0f
    )))

    private fun layerBounds(b: Rect) {
        val half = b.width() * 0.75f
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        layer.set((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
    }

    private fun drawArt(canvas: Canvas, b: Rect, foregroundOnly: Boolean, filter: ColorFilter?) {
        if (src is AdaptiveIconDrawable) {
            layerBounds(b)
            if (!foregroundOnly) src.background?.let { it.setBounds(layer); it.draw(canvas) }
            src.foreground?.let {
                it.setBounds(layer)
                it.colorFilter = filter
                it.draw(canvas)
                it.colorFilter = null
            }
        } else {
            if (!foregroundOnly) {
                paint.style = Paint.Style.FILL
                paint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom,
                    Color.rgb(248, 249, 251), Color.rgb(222, 225, 232), Shader.TileMode.CLAMP)
                canvas.drawRect(rect, paint)
                paint.shader = null
            }
            val inset = (b.width() * 0.16f).toInt()
            src.setBounds(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
            src.colorFilter = filter
            src.draw(canvas)
            src.colorFilter = null
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        if (b != built) { rect.set(b); path.set(GlassKit.superellipse(rect)); built.set(b) }
        val save = canvas.save()
        canvas.clipPath(path)
        if (style == 1) {
            tile.setBounds(b)
            tile.callback = callback
            tile.draw(canvas)
            drawArt(canvas, b, true, mono)
        } else {
            drawArt(canvas, b, false, null)
            if (style == 2) {
                paint.style = Paint.Style.FILL
                paint.shader = null
                paint.color = Color.argb(125, 0, 0, 0)
                canvas.drawRect(rect, paint)
            }
        }
        // Soft top light and an inner edge, as on iOS 26+ icons.
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom,
            intArrayOf(Color.argb(44, 255, 255, 255), Color.TRANSPARENT, Color.argb(26, 0, 0, 0)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(rect, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.6f * density
        paint.color = Color.argb(70, 255, 255, 255)
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** A home-screen folder: glass squircle with a 3x3 preview of its apps. */
class FolderPreview(ctx: Context, private val minis: List<Drawable>, glass: Drawable) : View(ctx) {
    init { background = glass }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val pad = w * 0.13f
        val gap = w * 0.045f
        val cell = (w - 2 * pad - 2 * gap) / 3f
        minis.take(9).forEachIndexed { i, d ->
            val l = pad + (i % 3) * (cell + gap)
            val t = pad + (i / 3) * (cell + gap)
            d.setBounds(l.toInt(), t.toInt(), (l + cell).toInt(), (t + cell).toInt())
            d.draw(canvas)
        }
    }
}

/** App Library category tile: up to three big icons plus a fourth slot (a big icon or a 2x2 cluster). */
class LibraryTile(
    ctx: Context,
    private val icons: List<Drawable>,
    private val more: List<Drawable>,
    glass: Drawable,
    private val onTap: (View, Int) -> Unit
) : View(ctx) {
    init { background = glass }

    private fun place(c: Canvas, d: Drawable, l: Float, t: Float, s: Float) {
        d.setBounds(l.toInt(), t.toInt(), (l + s).toInt(), (t + s).toInt())
        d.draw(c)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val pad = w * 0.09f
        val gap = w * 0.07f
        val cell = (w - 2 * pad - gap) / 2f
        for (slot in 0 until 4) {
            val l = pad + (slot % 2) * (cell + gap)
            val t = pad + (slot / 2) * (cell + gap)
            if (slot < 3 || more.isEmpty()) {
                icons.getOrNull(slot)?.let { place(canvas, it, l, t, cell) }
            } else {
                val g = gap * 0.6f
                val mc = (cell - g) / 2f
                more.take(4).forEachIndexed { i, d -> place(canvas, d, l + (i % 2) * (mc + g), t + (i / 2) * (mc + g), mc) }
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val col = if (e.x < width / 2f) 0 else 1
            val row = if (e.y < height / 2f) 0 else 1
            onTap(this, row * 2 + col)
        }
        return true
    }
}

class PageDots(ctx: Context) : View(ctx) {
    var count = 1
        set(value) { field = value; invalidate() }
    var position = 0f
        set(value) { field = value; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val r = 3f * d
        val gap = 10f * d
        val total = count * 2 * r + (count - 1) * gap
        var x = (width - total) / 2f + r
        for (i in 0 until count) {
            val near = (1f - minOf(1f, abs(i - position))).coerceIn(0f, 1f)
            paint.color = Color.argb(95 + (160 * near).toInt(), 255, 255, 255)
            canvas.drawCircle(x, height / 2f, r, paint)
            x += 2 * r + gap
        }
    }
}

/** Horizontal pager that snaps to whole pages. */
class PagerScroll(ctx: Context, private val onPosition: (Float) -> Unit) : HorizontalScrollView(ctx) {
    var pageWidth = 0
    private var tracker: VelocityTracker? = null

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isFillViewport = true
        setOnScrollChangeListener { _, x, _, _, _ -> if (pageWidth > 0) onPosition(x / pageWidth.toFloat()) }
    }

    override fun fling(velocityX: Int) {}

    fun goTo(page: Int) { smoothScrollTo(page * pageWidth, 0) }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val t = tracker ?: VelocityTracker.obtain().also { tracker = it }
        t.addMovement(ev)
        val handled = super.onTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            t.computeCurrentVelocity(1000)
            val vx = t.xVelocity
            t.recycle()
            tracker = null
            if (pageWidth > 0) {
                val maxPage = maxOf(0, ((getChildAt(0)?.width ?: 0) / pageWidth) - 1)
                var page = (scrollX + pageWidth / 2) / pageWidth
                if (vx < -900f) page = scrollX / pageWidth + 1
                else if (vx > 900f) page = scrollX / pageWidth
                goTo(page.coerceIn(0, maxPage))
            }
        }
        return handled
    }
}
