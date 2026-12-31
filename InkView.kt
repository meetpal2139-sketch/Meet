package app.inkwell.ui

import android.content.Context
import android.graphics.*
import android.util.LruCache
import android.view.*
import android.widget.OverScroller
import app.inkwell.data.Page
import app.inkwell.domain.*
import kotlin.math.*

class InkView(context: Context) : View(context) {
    lateinit var vm: EditorViewModel
    var tool = "Ballpoint"
    var color = 0xFF1B1F3BL
    var size = 5f
    var finger = false
    var onSwitch: () -> Unit = {}
    private var erasing = false
    private var keyErase = false
    init { isFocusable = true; isFocusableInTouchMode = true }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); post { requestFocus() } }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val first = event.repeatCount == 0
        when (keyCode) {
            KeyEvent.KEYCODE_PAGE_UP -> if (first) { vm.undo(); invalidate() }
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_STYLUS_BUTTON_SECONDARY -> if (first) onSwitch()
            KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY -> keyErase = true
            else -> {
                if (first && !event.isSystem) android.widget.Toast.makeText(context, "Pen key $keyCode", android.widget.Toast.LENGTH_SHORT).show()
                return super.onKeyDown(keyCode, event)
            }
        }
        return true
    }
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY) return super.onKeyUp(keyCode, event)
        keyErase = false
        return true
    }
    var onPage: (Int) -> Unit = {}
    var onPick: (Int) -> Unit = {}
    private var zoom = 1f
    private var tx = 0f
    private var ty = 0f
    private var current = 0
    private var drawId = -1
    private var drawPage: Page? = null
    private val live = mutableListOf<Pt>()
    private var count = 0
    private var bar = false
    private val dp = context.resources.displayMetrics.density
    private val thumb get() = 72 * dp
    private var lx = 0f
    private var ly = 0f
    private var span = 0f
    private var tracker: VelocityTracker? = null
    private val scroller = OverScroller(context)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val images = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 4).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val loader = java.util.concurrent.Executors.newFixedThreadPool(2)
    private val loading = HashSet<String>()
    private fun image(path: String): Bitmap? {
        val cached = images.get(path)
        if (cached == null && !bar && loading.add(path)) loader.execute {
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            val bitmap = BitmapFactory.decodeFile(path, options)
            if (bitmap != null) post { images.put(path, bitmap); loading.remove(path); invalidate() }
        }
        return cached
    }
    private val s get() = width / 1000f * zoom

    private var tops = FloatArray(1)
    private var topsFor: List<Page>? = null
    private fun top(index: Int): Float {
        val pages = vm.pages
        if (topsFor !== pages) {
            tops = FloatArray(pages.size + 1)
            pages.forEachIndexed { i, p -> tops[i + 1] = tops[i] + 1000 * p.ratio + 20 }
            topsFor = pages
        }
        return tops[index.coerceIn(0, pages.size)]
    }
    private fun pageAt(y: Float): Int {
        var low = 0
        var high = vm.pages.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) / 2
            if (top(mid) <= y) { found = mid; low = mid + 1 } else high = mid - 1
        }
        return found
    }
    private fun clamp() {
        val w = 1000 * s
        tx = if (w <= width) (width - w) / 2 else tx.coerceIn(width - w, 0f)
        ty = ty.coerceIn(min(0f, height - top(vm.pages.size) * s), 0f)
        val middle = (height / 2 - ty) / s
        val i = maxOf(0, pageAt(middle))
        if (i != current) { current = i; post { onPage(i) } }
    }
    fun zoomBy(factor: Float, x: Float = width / 2f, y: Float = height / 2f) {
        val old = s
        zoom = if (factor == 0f) 1f else (zoom * factor).coerceIn(0.5f, 5f)
        tx = x - (x - tx) * s / old; ty = y - (y - ty) * s / old
        clamp(); invalidate()
    }
    fun goTo(index: Int) { ty = -top(index) * s; clamp(); invalidate() }

    override fun onDraw(canvas: Canvas) {
        canvas.clipRect(0, 0, width, height); canvas.drawColor(0xFF6B7280.toInt())
        if (width == 0) return
        clamp()
        canvas.save(); canvas.translate(tx, ty); canvas.scale(s, s)
        val first = maxOf(0, pageAt(-ty / s))
        var y = top(first)
        for (index in first until vm.pages.size) {
            if (y * s + ty > height) break
            val page = vm.pages[index]
            val h = 1000 * page.ratio
            if ((y + h) * s + ty >= 0 && y * s + ty <= height) {
                canvas.save(); canvas.translate(0f, y); canvas.clipRect(0f, 0f, 1000f, h)
                paper(canvas, page, h)
                val dark = page.image == null && Color.luminance(page.paper.toInt()) < 0.2f
                vm.inks[page.id]?.forEach { ink(canvas, it.points, it.stroke.tool, it.stroke.color.toInt(), it.stroke.width, dark) }
                if (page.id == drawPage?.id) ink(canvas, live, tool, color.toInt(), size, dark)
                canvas.restore()
            }
            y += h + 20
        }
        canvas.restore()
        val total = top(vm.pages.size) * s
        if (total > height) {
            val at = -ty / (total - height) * (height - thumb)
            paint.style = Paint.Style.FILL; paint.color = if (bar) 0xFF2563EB.toInt() else 0xCC374151.toInt()
            canvas.drawRoundRect(width - 18 * dp, at, width - 4 * dp, at + thumb, 7 * dp, 7 * dp, paint)
            if (bar) {
                paint.textSize = 18 * dp; paint.textAlign = Paint.Align.RIGHT
                canvas.drawRoundRect(width - 130 * dp, at + 18 * dp, width - 28 * dp, at + 54 * dp, 8 * dp, 8 * dp, paint)
                paint.color = Color.WHITE
                canvas.drawText("Page ${current + 1}", width - 40 * dp, at + 42 * dp, paint)
            }
        }
    }

    private fun paper(c: Canvas, page: Page, h: Float) {
        paint.style = Paint.Style.FILL; paint.color = page.paper.toInt()
        c.drawRect(0f, 0f, 1000f, h, paint)
        page.image?.let { path ->
            val b = image(path)
            if (b != null) c.drawBitmap(b, null, RectF(0f, 0f, 1000f, h), paint)
            return
        }
        paint.color = 0x70808A9C; paint.strokeWidth = 1.2f
        fun row(y: Float, from: Float = 0f, to: Float = 1000f) = c.drawLine(from, y, to, y, paint)
        fun col(x: Float, from: Float = 0f, to: Float = h) = c.drawLine(x, from, x, to, paint)
        fun every(step: Int, block: (Float) -> Unit) = (step until h.toInt() step step).forEach { block(it.toFloat()) }
        when (page.template) {
            "Ruled" -> every(50) { row(it) }
            "Grid", "Engineering" -> {
                val step = if (page.template == "Grid") 50 else 20
                every(step) { row(it) }
                for (x in step until 1000 step step) col(x.toFloat())
            }
            "Dotted" -> every(50) { for (x in 1..19) c.drawCircle(x * 50f, it, 2f, paint) }
            "Cornell" -> { every(50) { if (it > 100 && it < h - 250) row(it, 280f) }; row(100f); row(h - 250); col(280f, 100f, h - 250) }
            "Music" -> every(150) { for (i in 0..4) row(it - 60 + i * 16, 60f, 940f) }
            "Planner" -> { every(70) { row(it); c.drawRect(40f, it - 48, 68f, it - 20, paint.apply { style = Paint.Style.STROKE }) }; col(180f) }
        }
    }

    private fun ink(c: Canvas, p: List<Pt>, tool: String, color: Int, w: Float, dark: Boolean) {
        if (p.isEmpty()) return
        paint.color = if (dark && Color.luminance(color) < 0.05f) Color.WHITE else color
        paint.strokeCap = if (tool == "Marker") Paint.Cap.SQUARE else Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND; paint.style = Paint.Style.STROKE
        if (tool == "Highlighter") paint.alpha = 90
        if (tool == "Pencil") paint.alpha = 150
        val path = Path().apply { moveTo(p[0].x, p[0].y) }
        var px = p[0].x
        var py = p[0].y
        val variable = tool == "Fountain" || tool == "Brush"
        for (i in 1 until p.size) {
            val a = p[i - 1]
            val b = p[i]
            val mx = (a.x + b.x) / 2
            val my = (a.y + b.y) / 2
            if (!variable) path.quadTo(a.x, a.y, mx, my) else {
                paint.strokeWidth = if (tool == "Brush") 1 + w * 2.5f * a.pressure.pow(1.5f) * min(1f, min(i, p.size - i) / 6f)
                    else w * (0.35f + abs(sin(atan2(b.y - a.y, b.x - a.x) - 0.785f))) * (0.5f + a.pressure / 2)
                var qx = px
                var qy = py
                for (k in 1..4) {
                    val t = k / 4f
                    val u = 1 - t
                    val x = u * u * px + 2 * u * t * a.x + t * t * mx
                    val y = u * u * py + 2 * u * t * a.y + t * t * my
                    c.drawLine(qx, qy, x, y, paint); qx = x; qy = y
                }
            }
            px = mx; py = my
        }
        paint.strokeWidth = when (tool) { "Highlighter" -> w * 5; "Marker" -> w * 2; "Pencil" -> w * 0.7f; else -> w }
        if (!variable) { path.lineTo(p.last().x, p.last().y); c.drawPath(path, paint) }
        else c.drawLine(px, py, p.last().x, p.last().y, paint)
    }

    private fun sample(x: Float, y: Float, pressure: Float) {
        val page = drawPage ?: return
        val pt = Pt((x - tx) / s, (y - ty) / s - top(vm.pages.indexOfFirst { it.id == page.id }), pressure.coerceIn(0f, 1f))
        if (erasing) vm.inks[page.id]?.filter { hits(it.points, pt.x, pt.y, 15f / zoom + it.stroke.width) }?.forEach { vm.erase(it) }
        else live.add(pt)
    }
    private fun start(e: MotionEvent, i: Int) {
        val y = (e.getY(i) - ty) / s
        drawPage = vm.pages.getOrNull(pageAt(y)) ?: return
        val button = e.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_SECONDARY) != 0
        erasing = tool == "Eraser" || keyErase || button || e.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER
        live.clear(); drawId = e.getPointerId(i); sample(e.getX(i), e.getY(i), e.getPressure(i))
    }
    private fun stop(save: Boolean) {
        val page = drawPage
        if (save && page != null && live.isNotEmpty()) vm.add(page.id, tool, color, size, live.toList())
        live.clear(); drawId = -1; drawPage = null
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        if (e.actionMasked == MotionEvent.ACTION_DOWN) requestFocus()
        val stylus = e.getToolType(i) == MotionEvent.TOOL_TYPE_STYLUS
        val action = e.actionMasked
        val total = top(vm.pages.size) * s
        if (action == MotionEvent.ACTION_DOWN) bar = total > height && e.x > width - 36 * dp
        if (bar) {
            scroller.forceFinished(true)
            ty = -((e.y - thumb / 2) / (height - thumb)).coerceIn(0f, 1f) * (total - height)
            clamp()
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) bar = false
            invalidate()
            return true
        }
        if (action == MotionEvent.ACTION_DOWN && tool == "Picker") {
            val dot = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            draw(Canvas(dot).apply { translate(-e.x, -e.y) })
            onPick(dot.getPixel(0, 0))
            return false
        }
        if (action == MotionEvent.ACTION_DOWN) { scroller.forceFinished(true); requestUnbufferedDispatch(e); tracker = VelocityTracker.obtain() }
        tracker?.addMovement(e)
        when (action) {
            MotionEvent.ACTION_DOWN -> { count = 0; if (stylus || finger) start(e, i) }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val penDown = drawId >= 0 && e.findPointerIndex(drawId).let { it >= 0 && e.getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS }
                if (stylus && !penDown) { stop(false); start(e, i) } else if (!penDown) stop(false)
                count = 0
            }
            MotionEvent.ACTION_MOVE -> if (drawId >= 0) {
                val p = e.findPointerIndex(drawId)
                if (p >= 0) {
                    for (h in 0 until e.historySize) sample(e.getHistoricalX(p, h), e.getHistoricalY(p, h), e.getHistoricalPressure(p, h))
                    sample(e.getX(p), e.getY(p), e.getPressure(p))
                }
            } else {
                val two = e.pointerCount > 1
                val x = if (two) (e.getX(0) + e.getX(1)) / 2 else e.x
                val y = if (two) (e.getY(0) + e.getY(1)) / 2 else e.y
                val d = if (two) hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)) else 0f
                if (count == e.pointerCount) {
                    if (two && span > 0) zoomBy(d / span, x, y)
                    tx += x - lx; ty += y - ly; clamp()
                }
                count = e.pointerCount; lx = x; ly = y; span = d
            }
            MotionEvent.ACTION_POINTER_UP -> { if (e.getPointerId(i) == drawId) stop(e.flags and MotionEvent.FLAG_CANCELED == 0); count = 0 }
            MotionEvent.ACTION_UP -> {
                if (drawId >= 0) stop(true) else tracker?.let {
                    it.computeCurrentVelocity(1000)
                    scroller.fling(tx.toInt(), ty.toInt(), it.xVelocity.toInt(), it.yVelocity.toInt(), -100000, 100000, -1000000, 0)
                }
                tracker?.recycle(); tracker = null
            }
            MotionEvent.ACTION_CANCEL -> { stop(false); tracker?.recycle(); tracker = null }
        }
        invalidate()
        return true
    }
    override fun computeScroll() {
        if (scroller.computeScrollOffset()) { tx = scroller.currX.toFloat(); ty = scroller.currY.toFloat(); clamp(); invalidate() }
    }
}
