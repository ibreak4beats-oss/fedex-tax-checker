package ca.scott.fedextax

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
    private lateinit var banner: TextView
    private lateinit var resultView: TextView
    private lateinit var checkView: CheckView
    private lateinit var overlay: FrameLayout
    private lateinit var overlayCheck: CheckView
    private lateinit var num: EditText
    private lateinit var rootView: LinearLayout
    private lateinit var scanBtn: Button
    private lateinit var checkBtn: Button
    private val navy = Color.rgb(11, 31, 75)
    private val purple = Color.rgb(77, 20, 140)
    private val orange = Color.rgb(255, 102, 0)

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

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(navy)
            setPadding(dp(12), dp(32), dp(12), dp(12))
        }

        status = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            visibility = View.GONE
            text = "Point the camera at the 12-digit tracking number."
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))

        banner = TextView(this).apply {
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(16), dp(8), dp(16))
            visibility = View.GONE
        }
        root.addView(banner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val frame = FrameLayout(this)
        preview = PreviewView(this)
        web = WebView(this).apply {
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = android.webkit.WebViewClient()
        }
        frame.addView(preview, ViewGroup.LayoutParams(-1, -1))
        frame.addView(web, ViewGroup.LayoutParams(-1, -1))
        resultView = TextView(this).apply {
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(Color.GRAY)
            isClickable = true
            visibility = View.GONE
        }
        frame.addView(resultView, ViewGroup.LayoutParams(-1, -1))
        checkView = CheckView(this).apply { visibility = View.GONE }
        frame.addView(checkView, ViewGroup.LayoutParams(-1, -1))
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })

        num = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 24f
            gravity = Gravity.CENTER
            hint = "12 digits"
            visibility = View.GONE
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        root.addView(num, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        scanBtn = Button(this).apply {
            text = "Scan again"
            setTextColor(Color.rgb(255, 102, 0))
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setShadowLayer(6f, 0f, 2f, Color.rgb(11, 31, 75))
            setBackgroundColor(Color.rgb(77, 20, 140))
            setOnClickListener { ensureCamera() }
        }
        checkBtn = Button(this).apply {
            text = "Check"
            setTextColor(Color.rgb(255, 102, 0))
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setShadowLayer(6f, 0f, 2f, Color.rgb(11, 31, 75))
            setBackgroundColor(Color.rgb(77, 20, 140))
            setOnClickListener { check() }
        }
        row.addView(scanBtn, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(checkBtn, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row, LinearLayout.LayoutParams(-1, -2))

        rootView = root
        val outer = FrameLayout(this)
        outer.addView(root, ViewGroup.LayoutParams(-1, -1))
        overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(77, 20, 140))
            isClickable = true
            visibility = View.GONE
        }
        overlayCheck = CheckView(this)
        overlay.addView(overlayCheck, ViewGroup.LayoutParams(-1, -1))
        outer.addView(overlay, ViewGroup.LayoutParams(-1, -1))
        setContentView(outer)
        applyBg(navy)
        ensureCamera()
    }

    private fun styleButtons(solid: Boolean, textColor: Int) {
        val bg = if (solid) purple else Color.TRANSPARENT
        scanBtn.setBackgroundColor(bg)
        checkBtn.setBackgroundColor(bg)
        scanBtn.setTextColor(textColor)
        checkBtn.setTextColor(textColor)
    }

    private fun applyBg(color: Int) {
        rootView.setBackgroundColor(color)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(color))
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = color
        window.navigationBarColor = color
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
        applyBg(navy)
        styleButtons(true, orange)
        banner.visibility = View.GONE
        resultView.visibility = View.GONE
        checkView.visibility = View.GONE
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
        val input = InputImage.fromMediaImage(img, proxy.imageInfo.rotationDegrees)
        recognizer.process(input)
            .addOnSuccessListener { t ->
                val f = findNumber(t.text)
                if (f != null) {
                    if (f == lastSeen) runOnUiThread { found(f) } else lastSeen = f
                }
            }
            .addOnCompleteListener { proxy.close() }
    }

    private fun findNumber(text: String): String? {
        val re = Regex("(?<!\\d)(\\d{4})[ \\t]+(\\d{4})[ \\t]+(\\d{4})(?!\\d)")
        for (line in text.split("\n")) {
            val m = re.find(line)
            if (m != null) return m.groupValues[1] + m.groupValues[2] + m.groupValues[3]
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
        applyBg(navy)
        val id = runId
        attempts = 0
        submitted = false
        preview.visibility = View.GONE
        web.visibility = View.VISIBLE
        showBanner("Checking…", navy)
        status.text = ""
        web.loadUrl(pageUrl)
        handler.postDelayed({ poll(id, n) }, 2500)
    }

    private fun showMark(bg: Int, cross: Boolean, stroke: Int) {
        styleButtons(false, if (cross) purple else orange)
        resultView.text = ""
        resultView.setBackgroundColor(bg)
        resultView.visibility = View.VISIBLE
        checkView.setMark(cross, stroke)
        checkView.visibility = View.VISIBLE
        checkView.finish()
        overlay.setBackgroundColor(bg)
        overlayCheck.setMark(cross, stroke)
        overlay.animate().cancel()
        overlay.alpha = 1f
        overlay.visibility = View.VISIBLE
        overlayCheck.play()
        handler.postDelayed({
            applyBg(bg)
            overlay.animate().alpha(0f).setDuration(600).withEndAction {
                overlay.visibility = View.GONE
            }.start()
        }, 3000)
    }

    private fun showBanner(text: String, color: Int) {
        styleButtons(false, orange)
        checkView.visibility = View.GONE
        resultView.text = text
        resultView.setBackgroundColor(color)
        resultView.visibility = View.VISIBLE
    }

    private fun poll(id: Int, n: String) {
        if (id != runId) return
        attempts++
        if (attempts > 45) {
            showBanner("No answer from FedEx. Tap Check to try again.", Color.DKGRAY)
            return
        }
        web.evaluateJavascript("document.body ? document.body.innerText : ''") { raw ->
            if (id != runId) return@evaluateJavascript
            val text = decode(raw).uppercase()
            val result = classify(text)
            if (result != null) {
                if (result.first == "PAID") showMark(purple, false, orange)
                else if (result.first.startsWith("NUMBER NOT FOUND")) showMark(orange, true, purple)
                else showBanner(result.first + "\n\n" + n, result.second)
                status.text = "Result for $n. Tap Scan again for another."
                return@evaluateJavascript
            }
            if (!submitted || attempts % 4 == 0) {
                web.evaluateJavascript(fillJs(n)) { r ->
                    val s = (r ?: "").trim('"')
                    if (id == runId && attempts > 12 && resultView.text.toString() == "Checking…") status.text = "Still trying… ($s)"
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

    private fun classify(t: String): Pair<String, Int>? = when {
        t.contains("PAYMENT COMPLETED") || t.contains("ALREADY PAID") ->
            Pair("PAID", Color.rgb(77, 20, 140))
        t.contains("PAYMENT PENDING") ->
            Pair("TAX OWING (payment pending)", Color.rgb(198, 40, 40))
        t.contains("PAYMENT FAILED") ->
            Pair("PAYMENT FAILED", Color.rgb(198, 40, 40))
        t.contains("EXPIRED") ->
            Pair("LINK EXPIRED", Color.rgb(239, 108, 0))
        t.contains("PLEASE MAKE SURE THE TRACKING NUMBER") ->
            Pair("NUMBER NOT FOUND. Check the digits.", Color.rgb(239, 108, 0))
        else -> null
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
        color = Color.rgb(255, 102, 0)
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
    }

    init {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    }

    private var progress = 0f
    private var cross = false

    fun setMark(isCross: Boolean, stroke: Int) {
        cross = isCross
        paint.color = stroke
        invalidate()
    }

    private var animator: android.animation.ValueAnimator? = null

    fun finish() {
        animator?.cancel()
        progress = 1f
        invalidate()
    }

    fun play() {
        animator?.cancel()
        progress = 0f
        animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1200
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun drawPart(c: android.graphics.Canvas, path: android.graphics.Path, fraction: Float) {
        if (fraction <= 0f) return
        val pm = android.graphics.PathMeasure(path, false)
        val seg = android.graphics.Path()
        pm.getSegment(0f, pm.length * fraction.coerceAtMost(1f), seg, true)
        c.drawPath(seg, paint)
    }

    override fun onDraw(c: android.graphics.Canvas) {
        val size = minOf(width, height) * 0.55f
        val r = size / 2f
        val cx = width / 2f
        val cy = height / 2f
        paint.strokeWidth = size * 0.07f
        val circle = android.graphics.Path()
        circle.addArc(cx - r, cy - r, cx + r, cy + r, -90f, 359.9f)
        val check = android.graphics.Path()
        check.moveTo(cx - r * 0.45f, cy + r * 0.02f)
        check.lineTo(cx - r * 0.1f, cy + r * 0.38f)
        check.lineTo(cx + r * 0.5f, cy - r * 0.3f)
        drawPart(c, circle, progress / 0.6f)
        if (cross) {
            val l1 = android.graphics.Path()
            l1.moveTo(cx - r * 0.35f, cy - r * 0.35f)
            l1.lineTo(cx + r * 0.35f, cy + r * 0.35f)
            val l2 = android.graphics.Path()
            l2.moveTo(cx + r * 0.35f, cy - r * 0.35f)
            l2.lineTo(cx - r * 0.35f, cy + r * 0.35f)
            drawPart(c, l1, (progress - 0.6f) / 0.2f)
            drawPart(c, l2, (progress - 0.8f) / 0.2f)
        } else {
            drawPart(c, check, (progress - 0.6f) / 0.4f)
        }
    }
}
