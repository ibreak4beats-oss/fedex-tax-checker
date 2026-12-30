Releaspackage ca.scott.fedextax

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONTokener
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private val pageUrl = "https://c2p.clearance.fedex.com/duty-tax/ui/public/en-ca/payment/trknbr"

    private lateinit var preview: PreviewView
    private lateinit var web: WebView
    private lateinit var status: TextView
    private lateinit var resultView: TextView
    private lateinit var checkView: CheckView
    private lateinit var arrowView: ArrowView
    private lateinit var boxView: BoxView
    private lateinit var frownView: FrownView
    private lateinit var frame: FrameLayout
    private lateinit var infoBox: LinearLayout
    private lateinit var nameView: TextView
    private lateinit var numView: TextView
    private lateinit var num: EditText
    private val navy = Color.rgb(7, 20, 55)
    private val orange = Color.rgb(204, 85, 0)

    private val executor = Executors.newSingleThreadExecutor()
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val handler = Handler(Looper.getMainLooper())
    private var provider: ProcessCameraProvider? = null
    private var analyzing = false
    private var lastSeen: String? = null
    private var runId = 0
    private var attempts = 0
    private var submitted = false

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startScan() else status.text = "Camera permission denied."
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun hideBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(navy))
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(navy)
        }

        status = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            visibility = View.GONE
            text = "Point the camera at the 12-digit tracking number."
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))

        frame = FrameLayout(this)
        preview = PreviewView(this)
        web = WebView(this).apply {
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = android.webkit.WebViewClient()
        }
        frame.addView(preview, ViewGroup.LayoutParams(-1, -1))
        frame.addView(web, ViewGroup.LayoutParams(-1, -1))
        boxView = BoxView(this)
        frame.addView(boxView, ViewGroup.LayoutParams(-1, -1))
        resultView = TextView(this).apply {
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(navy)
            isClickable = true
            visibility = View.GONE
        }
        frame.addView(resultView, ViewGroup.LayoutParams(-1, -1))
        checkView = CheckView(this).apply { visibility = View.GONE }
        frame.addView(checkView, ViewGroup.LayoutParams(-1, -1))
        arrowView = ArrowView(this).apply { visibility = View.GONE }
        frame.addView(arrowView, ViewGroup.LayoutParams(-1, -1))
        frownView = FrownView(this).apply { visibility = View.GONE }
        frame.addView(frownView, ViewGroup.LayoutParams(-1, -1))
        nameView = TextView(this).apply {
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(orange)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        numView = TextView(this).apply {
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(orange)
        }
        infoBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            addView(nameView, LinearLayout.LayoutParams(-2, -2))
            addView(numView, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        }
        frame.addView(infoBox, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))

        num = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 24f
            gravity = Gravity.CENTER
            hint = "12 digits"
            visibility = View.GONE
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        root.addView(num, LinearLayout.LayoutParams(-1, -2))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(navy)
            setPadding(dp(16), dp(8), dp(16), dp(20))
        }
        val scanBtn = niceButton("Scan again") { ensureCamera() }
        val checkBtn = niceButton("Check") { check() }
        row.addView(scanBtn, LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginEnd = dp(8) })
        row.addView(checkBtn, LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(8) })
        root.addView(row, LinearLayout.LayoutParams(-1, -2))

        setContentView(root)
        hideBars()
        ensureCamera()
    }

    private fun niceButton(label: String, onTap: () -> Unit): Button {
        val radius = dp(28).toFloat()
        val normal = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.TRANSPARENT)
            setStroke(dp(2), orange)
        }
        val pressed = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.argb(80, 204, 85, 0))
            setStroke(dp(2), orange)
        }
        val states = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
        return Button(this).apply {
            text = label
            setTextColor(orange)
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = states
            stateListAnimator = null
            setOnClickListener { onTap() }
        }
    }

    private fun ensureCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startScan()
        } else {
            askCamera.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startScan() {
        runId++
        resultView.visibility = View.GONE
        checkView.visibility = View.GONE
        arrowView.stop()
        frownView.stop()
        infoBox.visibility = View.GONE
        boxView.clear()
        boxView.visibility = View.VISIBLE
        web.visibility = View.GONE
        preview.visibility = View.VISIBLE
        status.text = "Point the camera at the 12-digit tracking number."
        lastSeen = null
        analyzing = true
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val p = future.get()
            provider = p
            val pv = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            val an = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            an.setAnalyzer(executor) { proxy -> analyze(proxy) }
            p.unbindAll()
            p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, an)
        }, ContextCompat.getMainExecutor(this))
    }

    @androidx.camera.core.ExperimentalGetImage
    private fun analyze(proxy: ImageProxy) {
        val img = proxy.image
        if (img == null || !analyzing) {
            proxy.close()
            return
        }
        val rot = proxy.imageInfo.rotationDegrees
        val iw = if (rot % 180 == 0) proxy.width else proxy.height
        val ih = if (rot % 180 == 0) proxy.height else proxy.width
        val input = InputImage.fromMediaImage(img, rot)
        recognizer.process(input)
            .addOnSuccessListener { t ->
                if (!analyzing) return@addOnSuccessListener
                val r = findNumberBox(t)
                if (r != null) {
                    val f = r.first
                    if (f == lastSeen) runOnUiThread { found(f) } else lastSeen = f
                } else {
                    boxView.clear()
                }
            }
            .addOnCompleteListener { proxy.close() }
    }

    private fun findNumberBox(t: com.google.mlkit.vision.text.Text): Pair<String, android.graphics.Rect?>? {
        val re = Regex("(?<!\\d)(\\d{4})[ \\t]+(\\d{4})[ \\t]+(\\d{4})(?!\\d)")
        for (block in t.textBlocks) {
            for (line in block.lines) {
                val m = re.find(line.text) ?: continue
                val g1 = m.groupValues[1]
                val g2 = m.groupValues[2]
                val g3 = m.groupValues[3]
                val els = line.elements
                var box: android.graphics.Rect? = null
                var i = 0
                while (i + 2 < els.size) {
                    if (els[i].text == g1 && els[i + 1].text == g2 && els[i + 2].text == g3) {
                        val a = els[i].boundingBox
                        val b = els[i + 1].boundingBox
                        val c = els[i + 2].boundingBox
                        if (a != null && b != null && c != null) {
                            val u = android.graphics.Rect(a)
                            u.union(b)
                            u.union(c)
                            box = u
                        }
                        break
                    }
                    i++
                }
                if (box == null) box = line.boundingBox
                return Pair(g1 + g2 + g3, box)
            }
        }
        return null
    }

    private fun found(n: String) {
        if (!analyzing) return
        analyzing = false
        provider?.unbindAll()
        num.setText(n)
        status.text = "Found a number. Make sure it matches your label, then tap Check."
    }

    private fun check() {
        val n = num.text.toString().filter { it.isDigit() }
        if (n.length != 12) {
            Toast.makeText(this, "Scan a 12-digit number first", Toast.LENGTH_SHORT).show()
            return
        }
        analyzing = false
        provider?.unbindAll()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(num.windowToken, 0)
        runId++
        val id = runId
        attempts = 0
        submitted = false
        preview.visibility = View.GONE
        boxView.visibility = View.GONE
        web.visibility = View.VISIBLE
        showChecking()
        status.text = ""
        web.loadUrl(pageUrl)
        handler.postDelayed({ poll(id, n) }, 2500)
    }

    private fun showChecking() {
        frownView.stop()
        infoBox.visibility = View.GONE
        checkView.visibility = View.GONE
        resultView.text = ""
        resultView.setBackgroundColor(navy)
        resultView.visibility = View.VISIBLE
        arrowView.start()
    }

    private fun showInfo(name: String, n: String) {
        nameView.text = name
        numView.text = n.chunked(4).joinToString(" ")
        val r = minOf(frame.width, frame.height) * 0.275f
        infoBox.translationY = r + dp(80)
        infoBox.visibility = View.VISIBLE
    }

    private fun showFace(happy: Boolean) {
        arrowView.stop()
        checkView.visibility = View.GONE
        resultView.text = ""
        resultView.setBackgroundColor(navy)
        resultView.visibility = View.VISIBLE
        frownView.start(happy)
    }

    private fun showMark(cross: Boolean) {
        arrowView.stop()
        frownView.stop()
        resultView.text = ""
        resultView.setBackgroundColor(navy)
        resultView.visibility = View.VISIBLE
        checkView.setMark(cross)
        checkView.visibility = View.VISIBLE
    }

    private fun showBanner(text: String) {
        infoBox.visibility = View.GONE
        arrowView.stop()
        frownView.stop()
        checkView.visibility = View.GONE
        resultView.text = text
        resultView.setBackgroundColor(navy)
        resultView.visibility = View.VISIBLE
    }

    private fun poll(id: Int, n: String) {
        if (id != runId) return
        attempts++
        if (attempts > 45) {
            showBanner("No answer from FedEx. Tap Check to try again.")
            return
        }
        web.evaluateJavascript("document.body ? document.body.innerText : ''") { raw ->
            if (id != runId) return@evaluateJavascript
            val text = decode(raw).uppercase()
            val result = classify(text)
            if (result != null) {
                when (result) {
                    "PAID" -> showFace(true)
                    "EXPIRED" -> showMark(false)
                    "NOTFOUND", "FAILED" -> showMark(true)
                    else -> showFace(false)
                }
                showInfo(labelFor(result), n)
                status.text = "Result for $n. Tap Scan again for another."
                return@evaluateJavascript
            }
            if (!submitted || attempts % 4 == 0) {
                web.evaluateJavascript(fillJs(n)) { r ->
                    val s = (r ?: "").trim('"')
                    if (id == runId && attempts > 12 && arrowView.visibility == View.VISIBLE) status.text = "Still trying… ($s)"
                    if (s.startsWith("tap:")) {
                        submitted = true
                        tap(s)
                    }
                }
            }
            handler.postDelayed({ poll(id, n) }, 800)
        }
    }

    private fun decode(raw: String?): String {
        if (raw == null) return ""
        return try {
            val v = JSONTokener(raw).nextValue()
            if (v is String) v else ""
        } catch (e: Exception) {
            ""
        }
    }

    private fun classify(t: String): String? = when {
        t.contains("PAYMENT COMPLETED") || t.contains("ALREADY PAID") -> "PAID"
        t.contains("PAYMENT PENDING") -> "PENDING"
        t.contains("PAYMENT FAILED") -> "FAILED"
        t.contains("EXPIRED") -> "EXPIRED"
        t.contains("PLEASE MAKE SURE THE TRACKING NUMBER") -> "NOTFOUND"
        else -> null
    }

    private fun labelFor(code: String): String = when (code) {
        "PAID" -> "Payment Completed"
        "PENDING" -> "Payment Pending"
        "FAILED" -> "Payment Failed"
        "EXPIRED" -> "Link Expired"
        else -> "Number Not Found"
    }

    private fun tap(s: String) {
        try {
            val p = s.split(":")
            val d = resources.displayMetrics.density
            val x = p[1].toFloat() * d
            val y = p[2].toFloat() * d
            val t = android.os.SystemClock.uptimeMillis()
            val down = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0)
            web.dispatchTouchEvent(down)
            down.recycle()
            handler.postDelayed({
                val t2 = android.os.SystemClock.uptimeMillis()
                val up = android.view.MotionEvent.obtain(t2 - 80, t2, android.view.MotionEvent.ACTION_UP, x, y, 0)
                web.dispatchTouchEvent(up)
                up.recycle()
            }, 80)
        } catch (e: Exception) {
        }
    }

    private fun fillJs(n: String): String = """
        (function(n){
          var inp=document.querySelector('input[placeholder*="racking" i]')||document.querySelector('input[type="text"]');
          if(!inp) return 'noinput';
          var setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;
          if(inp.value!==n){
            inp.focus(); setter.call(inp,n);
            inp.dispatchEvent(new Event('input',{bubbles:true}));
            inp.dispatchEvent(new KeyboardEvent('keydown',{bubbles:true,key:'0'}));
            inp.dispatchEvent(new KeyboardEvent('keyup',{bubbles:true,key:'0'}));
            inp.dispatchEvent(new Event('change',{bubbles:true}));
            inp.dispatchEvent(new Event('blur',{bubbles:true}));
            return 'filled';
          }
          function vis(x){var r=x.getBoundingClientRect();var cs=getComputedStyle(x);return r.width>0&&r.height>0&&cs.visibility!=='hidden'&&cs.display!=='none';}
          var all=[].slice.call(document.querySelectorAll('button,a,input[type=submit],input[type=button],[role=button],div,span'));
          var m=all.filter(function(x){return ((x.innerText||x.value||'').trim().toUpperCase()==='NEXT');});
          if(!m.length) return 'nobutton';
          var v=m.filter(vis);
          if(!v.length) return 'nonevisible';
          var pref=v.filter(function(x){return /^(BUTTON|A|INPUT)${'$'}/.test(x.tagName)||x.getAttribute('role')==='button';});
          var b=pref.length?pref[0]:v[v.length-1];
          if(b.disabled||b.getAttribute('aria-disabled')==='true'){
            inp.dispatchEvent(new KeyboardEvent('keyup',{bubbles:true,key:'1'}));
            inp.dispatchEvent(new Event('blur',{bubbles:true}));
            return 'disabled';
          }
          b.scrollIntoView({block:'center'});
          var r=b.getBoundingClientRect();
          return 'tap:'+Math.round(r.left+r.width/2)+':'+Math.round(r.top+r.height/2)+':'+b.tagName+':'+v.length+'/'+m.length;
        })('$n')
    """.trimIndent()

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
    }
}

class CheckView(ctx: android.content.Context) : View(ctx) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        color = Color.rgb(204, 85, 0)
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
    }

    private var cross = false

    fun setMark(isCross: Boolean) {
        cross = isCross
        invalidate()
    }

    override fun onDraw(c: android.graphics.Canvas) {
        val size = minOf(width, height) * 0.55f
        val r = size / 2f
        val cx = width / 2f
        val cy = height / 2f
        paint.strokeWidth = size * 0.07f
        c.drawCircle(cx, cy, r, paint)
        if (cross) {
            c.drawLine(cx - r * 0.35f, cy - r * 0.35f, cx + r * 0.35f, cy + r * 0.35f, paint)
            c.drawLine(cx + r * 0.35f, cy - r * 0.35f, cx - r * 0.35f, cy + r * 0.35f, paint)
        } else {
            val check = android.graphics.Path()
            check.moveTo(cx - r * 0.45f, cy + r * 0.02f)
            check.lineTo(cx - r * 0.1f, cy + r * 0.38f)
            check.lineTo(cx + r * 0.5f, cy - r * 0.3f)
            c.drawPath(check, paint)
        }
    }
}

class ArrowView(ctx: android.content.Context) : View(ctx) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
        color = Color.rgb(204, 85, 0)
    }
    private var pulse = 1f
    private var animator: android.animation.ValueAnimator? = null

    fun start() {
        visibility = VISIBLE
        animator?.cancel()
        animator = android.animation.ValueAnimator.ofFloat(0.6f, 1f).apply {
            duration = 700
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE
            addUpdateListener {
                pulse = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stop() {
        animator?.cancel()
        animator = null
        visibility = GONE
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: android.graphics.Canvas) {
        val u = minOf(width, height) * 0.5f
        val cx = width / 2f
        val cy = height / 2f
        paint.alpha = (255 * pulse).toInt()
        val a = android.graphics.Path()
        a.moveTo(cx - u * 0.4f, cy - u * 0.17f)
        a.lineTo(cx - u * 0.1f, cy - u * 0.17f)
        a.lineTo(cx - u * 0.1f, cy - u * 0.45f)
        a.lineTo(cx + u * 0.4f, cy)
        a.lineTo(cx - u * 0.1f, cy + u * 0.45f)
        a.lineTo(cx - u * 0.1f, cy + u * 0.17f)
        a.lineTo(cx - u * 0.4f, cy + u * 0.17f)
        a.close()
        c.save()
        c.scale(pulse, pulse, cx, cy)
        c.drawPath(a, paint)
        c.restore()
    }
}

class BoxView(ctx: android.content.Context) : View(ctx) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        color = Color.rgb(77, 20, 140)
        strokeWidth = 6f * ctx.resources.displayMetrics.density
    }
    private var box: android.graphics.RectF? = null
    private var srcW = 1
    private var srcH = 1

    fun setBox(r: android.graphics.Rect, w: Int, h: Int) {
        box = android.graphics.RectF(r)
        srcW = if (w > 0) w else 1
        srcH = if (h > 0) h else 1
        invalidate()
    }

    fun clear() {
        box = null
        invalidate()
    }

    override fun onDraw(c: android.graphics.Canvas) {
        val b = box ?: return
        val scale = maxOf(width / srcW.toFloat(), height / srcH.toFloat())
        val dx = (width - srcW * scale) / 2f
        val dy = (height - srcH * scale) / 2f
        val pad = 10f * resources.displayMetrics.density
        val r = android.graphics.RectF(
            b.left * scale + dx - pad,
            b.top * scale + dy - pad,
            b.right * scale + dx + pad,
            b.bottom * scale + dy + pad
        )
        c.drawRoundRect(r, pad, pad, paint)
    }
}

class FrownView(ctx: android.content.Context) : View(ctx) {
    private val stroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        color = Color.rgb(204, 85, 0)
        strokeCap = android.graphics.Paint.Cap.ROUND
    }
    private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
        color = Color.rgb(204, 85, 0)
    }
    private val tearPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
        color = Color.rgb(77, 20, 140)
    }
    private var running = false
    private var happy = false
    private var startTime = 0L

    fun start(isHappy: Boolean) {
        happy = isHappy
        visibility = VISIBLE
        startTime = android.os.SystemClock.uptimeMillis()
        running = true
        invalidate()
    }

    fun stop() {
        running = false
        visibility = GONE
    }

    private fun ease(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return 1f - (1f - x) * (1f - x) * (1f - x)
    }

    override fun onDraw(c: android.graphics.Canvas) {
        if (!running) return
        val f = (android.os.SystemClock.uptimeMillis() - startTime) / 45f
        val size = minOf(width, height) * 0.55f
        val cx = width / 2f
        val cy = height / 2f
        val bob = if (f >= 34f) Math.sin(((f - 34f) / 30f) * 2.0 * Math.PI).toFloat() * 0.012f else 0f
        val r = size / 2f * (1f + bob)
        val sw = size * 0.07f

        stroke.strokeWidth = sw
        val p = ease(f / 16f)
        if (p > 0f) {
            c.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, 359.5f * p, false, stroke)
        }

        val e = ease((f - 14f) / 6f)
        if (e > 0f) {
            val er = r * 0.085f * e
            c.drawCircle(cx - r * 0.33f, cy - r * 0.2f, er, fill)
            c.drawCircle(cx + r * 0.33f, cy - r * 0.2f, er, fill)
        }

        val m = ease((f - 20f) / 14f)
        if (m > 0f) {
            stroke.strokeWidth = sw * 0.8f
            if (happy) {
                val mr = r * 0.45f
                val mcy = cy - r * 0.05f
                c.drawArc(cx - mr, mcy - mr, cx + mr, mcy + mr, 135f, -90f * m, false, stroke)
            } else {
                val mr = r * 0.4f
                val mcy = cy + r * 0.55f
                c.drawArc(cx - mr, mcy - mr, cx + mr, mcy + mr, 225f, 90f * m, false, stroke)
            }
        }

        if (!happy && f >= 38f) {
            val t = ((f - 38f) % 26f) / 26f
            val tx = cx + r * 0.33f
            val ty = cy - r * 0.2f + r * 0.14f + t * r * 0.55f
            val tr = r * 0.05f * (1f - 0.4f * t)
            c.drawCircle(tx, ty, tr, tearPaint)
            val drop = android.graphics.Path()
            drop.moveTo(tx, ty - tr * 2.2f)
            drop.lineTo(tx - tr * 0.9f, ty - tr * 0.4f)
            drop.lineTo(tx + tr * 0.9f, ty - tr * 0.4f)
            drop.close()
            c.drawPath(drop, tearPaint)
        }

        postInvalidateOnAnimation()
    }
}ed on: 1996-01-01
