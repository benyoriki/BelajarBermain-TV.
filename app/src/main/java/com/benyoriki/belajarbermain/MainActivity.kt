package com.benyoriki.belajarbermain

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Pembungkus WebView untuk Android TV / Google TV (Xiaomi TV).
 *
 * Versi 1.1: kontrol remote dibuat jauh lebih mudah.
 *  - Navigasi panah (D-pad) berbasis posisi di layar untuk semua tombol/kartu di situs,
 *    dengan bingkai fokus kuning yang jelas, scroll otomatis, dan fokus awal otomatis.
 *  - Tombol OK = klik. Tombol MENU (atau INFO/SETTINGS) = mode kursor (mouse virtual)
 *    untuk bagian situs yang tidak bisa dipilih dengan fokus biasa. BACK keluar dari mode kursor.
 *  - CH+/CH- atau PageUp/PageDown = gulir halaman. Play/Pause = putar/jeda media.
 *    Rewind/Fast-forward = mundur/maju 10 detik.
 *  - Fokus selalu dikembalikan ke WebView supaya panah tidak "nyasar" ke tombol lain.
 *  - Situs/PWA tidak diubah: skrip remote disuntikkan dari aplikasi dan mengalah bila
 *    situs sendiri (tv.js) sudah menangani tombol tersebut.
 */
class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private lateinit var loading: View
    private lateinit var errorBox: View
    private lateinit var errorMsg: TextView

    private var pageFailed = false
    private var lastBackAt = 0L

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        web = findViewById(R.id.web)
        loading = findViewById(R.id.loading)
        errorBox = findViewById(R.id.error_box)
        errorMsg = findViewById(R.id.error_msg)
        val retryBtn = findViewById<View>(R.id.btn_retry)
        val exitBtn = findViewById<View>(R.id.btn_exit)

        retryBtn.setOnClickListener { retry() }
        exitBtn.setOnClickListener { finish() }

        configureWebView()
        hideSystemBars()

        onBackPressedDispatcher.addCallback(this) { handleBack() }

        if (savedInstanceState == null) {
            web.loadUrl(START_URL)
        } else {
            web.restoreState(savedInstanceState)
            if (web.url == null) web.loadUrl(START_URL)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun configureWebView() {
        web.apply {
            setBackgroundColor(0xFF000000.toInt())
            isFocusable = true
            isFocusableInTouchMode = true
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addJavascriptInterface(RcBridge(), "AndroidRC")
        }
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = userAgentString + " BelajarBermainTV/" + BuildConfig.VERSION_NAME
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (isAllowed(request.url)) return false
                Toast.makeText(this@MainActivity, R.string.external_blocked, Toast.LENGTH_SHORT).show()
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                pageFailed = false
                errorBox.visibility = View.GONE
                loading.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (pageFailed) return
                loading.visibility = View.GONE
                errorBox.visibility = View.GONE
                view.evaluateJavascript(RC_SCRIPT, null)
                view.requestFocus()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) showError(R.string.error_offline)
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                if (request.isForMainFrame && errorResponse.statusCode >= 500) showError(R.string.error_server)
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                showError(R.string.error_ssl)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                recreate()
                return true
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                request.deny()
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                callback?.invoke(origin, false, false)
            }
        }
    }

    /** Jembatan kecil untuk skrip remote (hanya untuk membuka keyboard layar). */
    private inner class RcBridge {
        @JavascriptInterface
        fun showKeyboard() {
            runOnUiThread {
                web.requestFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(web, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun isAllowed(uri: Uri): Boolean {
        val scheme = uri.scheme ?: return false
        if (scheme == "about" || scheme == "data") return true
        if (scheme != "https") return false
        val host = uri.host ?: return false
        return ALLOWED_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    private fun isOnHome(): Boolean {
        val url = web.url ?: return true
        val path = Uri.parse(url).path ?: return true
        return path.isEmpty() || path == "/" || path == "/BelajarBermain" || path == "/BelajarBermain/"
    }

    private fun showError(messageRes: Int) {
        pageFailed = true
        loading.visibility = View.GONE
        errorMsg.setText(messageRes)
        errorBox.visibility = View.VISIBLE
        findViewById<View>(R.id.btn_retry).requestFocus()
    }

    private fun retry() {
        pageFailed = false
        errorBox.visibility = View.GONE
        loading.visibility = View.VISIBLE
        val current = web.url
        if (current.isNullOrBlank() || current.startsWith("about:") || current.startsWith("data:")) {
            web.loadUrl(START_URL)
        } else {
            web.reload()
        }
        web.requestFocus()
    }

    private fun js(code: String) {
        web.evaluateJavascript(code, null)
    }

    /** BACK: tutup mode kursor -> tangani di situs -> mundur -> (di beranda) tekan dua kali untuk keluar. */
    private fun handleBack() {
        if (errorBox.visibility == View.VISIBLE) {
            confirmExit()
            return
        }
        val script = "(function(){try{" +
            "if(window.__rc&&window.__rc.exitPointer()){return true}" +
            "return !!(window.__tvBack&&window.__tvBack())" +
            "}catch(e){return false}})()"
        web.evaluateJavascript(script) { value ->
            if (value == "true") return@evaluateJavascript
            if (!isOnHome()) {
                if (web.canGoBack()) web.goBack() else web.loadUrl(START_URL)
            } else {
                confirmExit()
            }
        }
    }

    private fun confirmExit() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBackAt < 2000L) {
            finish()
        } else {
            lastBackAt = now
            Toast.makeText(this, R.string.press_back_again, Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Tombol remote
    // ---------------------------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Saat layar error tampil, biarkan fokus bawaan memilih Coba Lagi / Keluar.
        if (errorBox.visibility == View.VISIBLE) return super.dispatchKeyEvent(event)

        val down = event.action == KeyEvent.ACTION_DOWN
        val first = down && event.repeatCount == 0

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER -> {
                // Pastikan WebView yang memegang fokus, bukan tombol tersembunyi di layout.
                if (!web.hasFocus()) web.requestFocus()
            }

            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_INFO,
            KeyEvent.KEYCODE_SETTINGS -> {
                if (first) js("window.__rc&&window.__rc.togglePointer()")
                return true
            }

            KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (down) js("window.__rc&&window.__rc.scroll('up')")
                return true
            }

            KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (down) js("window.__rc&&window.__rc.scroll('down')")
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (first) js("(window.__tvMedia?window.__tvMedia():(window.__rc&&window.__rc.media()))")
                return true
            }

            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (first) js("window.__rc&&window.__rc.seek(-10)")
                return true
            }

            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (first) js("window.__rc&&window.__rc.seek(10)")
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------------------------------------------------------------------------------
    // Siklus hidup
    // ---------------------------------------------------------------------------------------

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
            if (errorBox.visibility != View.VISIBLE) web.requestFocus()
        }
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        web.resumeTimers()
        if (errorBox.visibility != View.VISIBLE) web.requestFocus()
    }

    override fun onPause() {
        web.onPause()
        web.pauseTimers()
        super.onPause()
    }

    override fun onDestroy() {
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
        super.onDestroy()
    }

    companion object {
        private const val START_URL = "https://benyoriki.github.io/BelajarBermain/"
        private val ALLOWED_HOSTS = listOf("benyoriki.github.io", "belajarbermain.online")
    }
}

/**
 * Skrip kontrol remote (disuntikkan setiap halaman selesai dimuat).
 * Catatan: jangan memakai tanda dolar atau tiga tanda kutip di dalam skrip ini.
 */
private const val RC_SCRIPT = """(function () {
  'use strict';
  if (window.__rc) { return; }

  var win = window, doc = document, root = doc.documentElement;
  var SEL = 'a[href],button,input:not([type=hidden]),select,textarea,summary,' +
    '[tabindex]:not([tabindex="-1"]),[role=button],[role=link],[role=tab],[role=menuitem],' +
    '[role=option],[role=checkbox],[role=radio],[role=switch],[onclick],[data-tv],[data-rc],' +
    'video[controls],audio[controls]';
  var PTR_TAGS = 'div,span,li,img,svg,p,figure,article,section,td';
  var KEYMAP = { ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right' };
  var CODEMAP = { 38: 'up', 40: 'down', 37: 'left', 39: 'right' };

  var pointerOn = false, px = 0, py = 0, speed = 0;
  var lastEl = null, lastMarked = null, enterEl = null, hoverEl = null;
  var cursorEl = null, toastEl = null, toastTimer = 0, moTimer = 0;

  function vw() { return win.innerWidth || root.clientWidth || 960; }
  function vh() { return win.innerHeight || root.clientHeight || 540; }
  function scale() { return Math.max(0.6, Math.min(2.5, vw() / 960)); }
  function clamp(v, a, b) { return Math.max(a, Math.min(b, v)); }

  function addStyle(css) {
    try {
      var s = new CSSStyleSheet();
      s.replaceSync(css);
      doc.adoptedStyleSheets = Array.prototype.concat.call([], doc.adoptedStyleSheets || [], [s]);
      return;
    } catch (e) { }
    var st = doc.createElement('style');
    st.textContent = css;
    (doc.head || root).appendChild(st);
  }

  addStyle(
    '[data-rc-focus]{outline:4px solid #ffc400!important;outline-offset:3px!important;' +
    'box-shadow:0 0 0 8px rgba(255,196,0,.35),0 8px 28px rgba(0,0,0,.4)!important;}' +
    '#__rc_cursor{position:fixed;left:0;top:0;width:34px;height:34px;z-index:2147483647;' +
    'pointer-events:none;display:none;will-change:transform;' +
    'filter:drop-shadow(0 2px 3px rgba(0,0,0,.65));}' +
    '#__rc_toast{position:fixed;left:50%;bottom:4vh;transform:translateX(-50%);max-width:90vw;' +
    'padding:.6em 1.2em;border-radius:999px;background:rgba(20,20,28,.93);color:#fff;' +
    'font:600 max(16px,1.55vw)/1.35 system-ui,sans-serif;z-index:2147483647;' +
    'pointer-events:none;opacity:0;transition:opacity .2s;text-align:center;}' +
    '#__rc_toast.on{opacity:1;}'
  );

  function ensureUI() {
    var host = doc.body || root;
    if (!cursorEl) {
      cursorEl = doc.createElement('div');
      cursorEl.id = '__rc_cursor';
      cursorEl.innerHTML = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="34" height="34">' +
        '<path d="M3 2l7 19 3-8 8-3z" fill="#fff" stroke="#111" stroke-width="1.6" stroke-linejoin="round"/></svg>';
    }
    if (!toastEl) {
      toastEl = doc.createElement('div');
      toastEl.id = '__rc_toast';
    }
    if (!cursorEl.isConnected) { host.appendChild(cursorEl); }
    if (!toastEl.isConnected) { host.appendChild(toastEl); }
  }

  function toast(msg, ms) {
    ensureUI();
    toastEl.textContent = msg;
    toastEl.className = 'on';
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { toastEl.className = ''; }, ms || 3500);
  }

  function isTextEntry(el) {
    if (!el || !el.tagName) { return false; }
    var t = el.tagName;
    if (t === 'TEXTAREA') { return true; }
    if (t === 'INPUT') {
      var ty = (el.type || 'text').toLowerCase();
      return ['text', 'search', 'url', 'tel', 'email', 'password', 'number'].indexOf(ty) >= 0;
    }
    return !!el.isContentEditable;
  }

  function isMedia(el) { return !!el && (el.tagName === 'VIDEO' || el.tagName === 'AUDIO'); }

  function natives() { return win.AndroidRC; }
  function showKeyboard() {
    try { if (natives() && natives().showKeyboard) { natives().showKeyboard(); } } catch (e) { }
  }

  function isNativeActivating(el) {
    var t = el.tagName;
    if (t === 'A' || t === 'BUTTON' || t === 'SUMMARY' || t === 'SELECT' || t === 'TEXTAREA') { return true; }
    if (t === 'INPUT') {
      var ty = (el.type || 'text').toLowerCase();
      return ['button', 'submit', 'reset', 'image', 'file', 'color', 'date', 'time', 'range'].indexOf(ty) >= 0;
    }
    return false;
  }

  function usable(el) {
    if (el.disabled || el.hidden || el.id === '__rc_cursor' || el.id === '__rc_toast') { return false; }
    if (el.getAttribute('aria-disabled') === 'true' || el.hasAttribute('data-rc-skip')) { return false; }
    var r = el.getBoundingClientRect();
    if (r.width < 8 || r.height < 8) { return false; }
    if (el.checkVisibility) {
      if (!el.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true })) { return false; }
    } else {
      var cs = getComputedStyle(el);
      if (cs.visibility === 'hidden' || cs.display === 'none' || cs.opacity === '0') { return false; }
    }
    var cx = r.left + r.width / 2, cy = r.top + r.height / 2;
    if (cx >= 0 && cy >= 0 && cx < vw() && cy < vh()) {
      var t = doc.elementFromPoint(cx, cy);
      if (t && t !== el && !el.contains(t) && !t.contains(el)) { return false; }
    }
    return true;
  }

  function collect() {
    var out = [], i, el;
    var nodes = doc.querySelectorAll(SEL);
    for (i = 0; i < nodes.length && i < 1500; i++) {
      el = nodes[i];
      if (usable(el)) { out.push(el); }
    }
    var more = doc.querySelectorAll(PTR_TAGS);
    var n = Math.min(more.length, 3000);
    for (i = 0; i < n; i++) {
      el = more[i];
      if (el.matches(SEL)) { continue; }
      if (getComputedStyle(el).cursor !== 'pointer') { continue; }
      var p = el.parentElement;
      if (p && getComputedStyle(p).cursor === 'pointer') { continue; }
      if (usable(el)) { out.push(el); }
    }
    // buang pembungkus yang berisi elemen lain yang bisa dipilih (ambil yang paling dalam)
    if (out.length < 700) {
      out = out.filter(function (c) {
        if (c.tagName === 'LABEL') { return true; }
        for (var j = 0; j < out.length; j++) {
          if (out[j] !== c && c.contains(out[j])) { return false; }
        }
        return true;
      });
    }
    return out;
  }

  function firstVisible(items) {
    var best = null, bs = Infinity, vhh = vh(), vww = vw();
    for (var i = 0; i < items.length; i++) {
      var r = items[i].getBoundingClientRect();
      if (r.bottom < 0 || r.top > vhh || r.right < 0 || r.left > vww) { continue; }
      if (isTextEntry(items[i])) { continue; }
      var s = Math.round(Math.max(0, r.top) / 40) * 100000 + Math.max(0, r.left);
      if (s < bs) { bs = s; best = items[i]; }
    }
    if (!best) {
      for (var k = 0; k < items.length; k++) {
        var rr = items[k].getBoundingClientRect();
        var ss = Math.abs(rr.top) * 10 + Math.abs(rr.left);
        if (ss < bs) { bs = ss; best = items[k]; }
      }
    }
    return best;
  }

  function current() {
    var a = doc.activeElement;
    if (a && a !== doc.body && a !== root && a.tagName !== 'IFRAME' && a.isConnected) {
      var r = a.getBoundingClientRect();
      if (r.width > 0 && r.height > 0) { return a; }
    }
    if (lastEl && lastEl.isConnected) {
      var lr = lastEl.getBoundingClientRect();
      if (lr.width > 0 && lr.height > 0) { return lastEl; }
    }
    return null;
  }

  function mark(el) {
    if (lastMarked && lastMarked !== el) { lastMarked.removeAttribute('data-rc-focus'); }
    el.setAttribute('data-rc-focus', '');
    lastMarked = el;
    lastEl = el;
  }

  function ensureVisible(el) {
    var r = el.getBoundingClientRect();
    var my = Math.min(80, vh() * 0.12), mx = Math.min(80, vw() * 0.08);
    if (r.top < my || r.bottom > vh() - my || r.left < mx || r.right > vw() - mx) {
      try {
        el.scrollIntoView({ block: r.height > vh() * 0.7 ? 'start' : 'center', inline: 'nearest', behavior: 'auto' });
      } catch (e) { el.scrollIntoView(); }
    }
  }

  function focusEl(el) {
    if (!el.hasAttribute('tabindex') && '|A|BUTTON|INPUT|SELECT|TEXTAREA|SUMMARY|VIDEO|AUDIO|'.indexOf('|' + el.tagName + '|') < 0) {
      el.setAttribute('tabindex', '-1');
    }
    try { el.focus({ preventScroll: true }); } catch (e) { el.focus(); }
    mark(el);
    ensureVisible(el);
  }

  doc.addEventListener('focusin', function (e) {
    var t = e.target;
    if (t && t !== doc.body && t !== root && t.setAttribute) { mark(t); }
  }, true);
  doc.addEventListener('focusout', function (e) {
    var t = e.target;
    if (t && t.removeAttribute) { t.removeAttribute('data-rc-focus'); }
  }, true);

  function gap(a1, a2, b1, b2) { return Math.max(0, Math.max(a1, b1) - Math.min(a2, b2)); }

  function score(c, r, dir) {
    var cx = c.left + c.width / 2, cy = c.top + c.height / 2;
    var rx = r.left + r.width / 2, ry = r.top + r.height / 2;
    var prim, orthGap, orthOff, cen;
    if (dir === 'right') {
      if (rx <= cx + 1 || r.right <= c.right) { return Infinity; }
      prim = Math.max(0, r.left - c.right); cen = rx - cx;
      orthGap = gap(c.top, c.bottom, r.top, r.bottom); orthOff = Math.abs(ry - cy);
    } else if (dir === 'left') {
      if (rx >= cx - 1 || r.left >= c.left) { return Infinity; }
      prim = Math.max(0, c.left - r.right); cen = cx - rx;
      orthGap = gap(c.top, c.bottom, r.top, r.bottom); orthOff = Math.abs(ry - cy);
    } else if (dir === 'down') {
      if (ry <= cy + 1 || r.bottom <= c.bottom) { return Infinity; }
      prim = Math.max(0, r.top - c.bottom); cen = ry - cy;
      orthGap = gap(c.left, c.right, r.left, r.right); orthOff = Math.abs(rx - cx);
    } else {
      if (ry >= cy - 1 || r.top >= c.top) { return Infinity; }
      prim = Math.max(0, c.top - r.bottom); cen = cy - ry;
      orthGap = gap(c.left, c.right, r.left, r.right); orthOff = Math.abs(rx - cx);
    }
    return prim + cen * 0.1 + orthGap * 3 + orthOff * 0.4;
  }

  function scrollerFor(el, dir) {
    var vert = (dir === 'up' || dir === 'down');
    var n = el;
    while (n && n !== doc.body && n !== root) {
      var cs = getComputedStyle(n);
      var o = vert ? cs.overflowY : cs.overflowX;
      if ((o === 'auto' || o === 'scroll') &&
        (vert ? n.scrollHeight > n.clientHeight + 4 : n.scrollWidth > n.clientWidth + 4)) { return n; }
      n = n.parentElement;
    }
    return null;
  }

  function scrollDir(dir, frac, from) {
    var vert = (dir === 'up' || dir === 'down');
    var sign = (dir === 'down' || dir === 'right') ? 1 : -1;
    var sc = from ? scrollerFor(from, dir) : null;
    var dx = vert ? 0 : sign * vw() * frac, dy = vert ? sign * vh() * frac : 0;
    if (sc) {
      var bx = sc.scrollLeft, by = sc.scrollTop;
      sc.scrollBy(dx * (sc.clientWidth / vw()), dy * (sc.clientHeight / vh()));
      if (sc.scrollLeft !== bx || sc.scrollTop !== by) { return true; }
    }
    var wx = win.pageXOffset, wy = win.pageYOffset;
    win.scrollBy(dx, dy);
    return win.pageXOffset !== wx || win.pageYOffset !== wy;
  }

  function move(dir) {
    var items = collect();
    if (!items.length) { return 'none'; }
    var cur = current();
    if (!cur) { focusEl(firstVisible(items)); return 'moved'; }
    var cr = cur.getBoundingClientRect();
    var best = null, bs = Infinity, br = null;
    for (var i = 0; i < items.length; i++) {
      var it = items[i];
      if (it === cur || it.contains(cur) || cur.contains(it)) { continue; }
      var r = it.getBoundingClientRect();
      var s = score(cr, r, dir);
      if (s < bs) { bs = s; best = it; br = r; }
    }
    if (best) {
      var off;
      if (dir === 'down') { off = br.top - vh(); }
      else if (dir === 'up') { off = -br.bottom; }
      else if (dir === 'right') { off = br.left - vw(); }
      else { off = -br.right; }
      var lim = (dir === 'up' || dir === 'down') ? vh() * 0.75 : vw() * 0.75;
      if (off > lim && scrollDir(dir, 0.75, cur)) { return 'scrolled'; }
      focusEl(best);
      return 'moved';
    }
    return scrollDir(dir, 0.75, cur) ? 'scrolled' : 'edge';
  }

  function keepInField(a, dir) {
    if (dir === 'up' || dir === 'down') {
      return a.tagName === 'TEXTAREA' && String(a.value || '').indexOf('\n') >= 0;
    }
    if (a.isContentEditable) { return true; }
    var s = a.selectionStart, e = a.selectionEnd;
    if (s === null || s === undefined) { return false; }
    if (dir === 'left') { return e > 0; }
    return s < String(a.value || '').length;
  }

  function seek(sec) {
    var a = doc.activeElement, m = isMedia(a) ? a : null;
    if (!m) {
      var all = doc.querySelectorAll('video,audio');
      for (var i = 0; i < all.length; i++) { if (!all[i].paused) { m = all[i]; break; } }
    }
    if (!m) { return false; }
    try { m.currentTime = Math.max(0, m.currentTime + sec); } catch (e) { return false; }
    return true;
  }

  function togglePlay(m) {
    try { if (m.paused) { m.play(); } else { m.pause(); } } catch (e) { }
  }

  function media() {
    var all = [].slice.call(doc.querySelectorAll('video,audio'));
    if (!all.length) { return false; }
    var i;
    for (i = 0; i < all.length; i++) { if (!all[i].paused && !all[i].ended) { all[i].pause(); return true; } }
    for (i = 0; i < all.length; i++) {
      var r = all[i].getBoundingClientRect();
      if (r.bottom > 0 && r.top < vh()) { togglePlay(all[i]); return true; }
    }
    togglePlay(all[0]);
    return true;
  }

  function tap(t, x, y) {
    var base = {
      bubbles: true, cancelable: true, composed: true, view: win, clientX: x, clientY: y,
      screenX: x, screenY: y, button: 0, pointerId: 1, pointerType: 'mouse', isPrimary: true
    };
    function ev(Ctor, type, buttons) {
      var o = {};
      for (var k in base) { o[k] = base[k]; }
      o.buttons = buttons;
      try { t.dispatchEvent(new Ctor(type, o)); } catch (e) { }
    }
    ev(win.PointerEvent || MouseEvent, 'pointerdown', 1);
    ev(MouseEvent, 'mousedown', 1);
    ev(win.PointerEvent || MouseEvent, 'pointerup', 0);
    ev(MouseEvent, 'mouseup', 0);
    ev(MouseEvent, 'click', 0);
  }

  function activate(el) {
    var r = el.getBoundingClientRect();
    tap(el, r.left + r.width / 2, r.top + r.height / 2);
  }

  /* ---------- Mode kursor ---------- */
  function drawCursor() {
    ensureUI();
    cursorEl.style.transform = 'translate(' + (px - 4) + 'px,' + (py - 3) + 'px)';
  }

  function hover(x, y) {
    var t = doc.elementFromPoint(x, y);
    var o = { bubbles: true, cancelable: true, composed: true, view: win, clientX: x, clientY: y };
    try {
      if (t !== hoverEl) {
        if (hoverEl) { hoverEl.dispatchEvent(new MouseEvent('mouseout', o)); }
        if (t) { t.dispatchEvent(new MouseEvent('mouseover', o)); }
        hoverEl = t;
      }
      if (t) {
        if (win.PointerEvent) { t.dispatchEvent(new PointerEvent('pointermove', o)); }
        t.dispatchEvent(new MouseEvent('mousemove', o));
      }
    } catch (e) { }
  }

  function setPointer(on) {
    on = !!on;
    if (on === pointerOn) { return; }
    pointerOn = on;
    ensureUI();
    if (on) {
      var c = current(), r = c ? c.getBoundingClientRect() : null;
      px = r ? clamp(r.left + r.width / 2, 0, vw() - 1) : vw() / 2;
      py = r ? clamp(r.top + r.height / 2, 0, vh() - 1) : vh() / 2;
      cursorEl.style.display = 'block';
      drawCursor();
      toast('Mode kursor: panah = gerak, OK = klik, MENU atau BACK = keluar', 4500);
    } else {
      cursorEl.style.display = 'none';
      toast('Mode tombol: panah = pindah, OK = pilih, MENU = mode kursor', 3500);
    }
  }

  function stepPointer(dir, repeat) {
    speed = repeat ? Math.min(speed * 1.1 + 0.6, 70) : 14;
    var d = speed * scale(), dx = 0, dy = 0;
    if (dir === 'left') { dx = -d; } else if (dir === 'right') { dx = d; }
    else if (dir === 'up') { dy = -d; } else { dy = d; }
    var edge = 36 * scale();
    var pushing = (dir === 'down' && py >= vh() - edge) || (dir === 'up' && py <= edge) ||
      (dir === 'right' && px >= vw() - edge) || (dir === 'left' && px <= edge);
    if (pushing) {
      var under = doc.elementFromPoint(px, py);
      var frac = clamp(d / vh() * 2.2, 0.05, 0.6);
      scrollDir(dir, frac, under);
    }
    px = clamp(px + dx, 0, vw() - 1);
    py = clamp(py + dy, 0, vh() - 1);
    drawCursor();
    hover(px, py);
  }

  function clickAt(x, y) {
    cursorEl.style.opacity = '.55';
    setTimeout(function () { if (cursorEl) { cursorEl.style.opacity = '1'; } }, 140);
    var t = doc.elementFromPoint(x, y);
    if (!t) { return; }
    if (isTextEntry(t)) { try { t.focus(); } catch (e) { } showKeyboard(); return; }
    if (isMedia(t)) { togglePlay(t); return; }
    tap(t, x, y);
  }

  /* ---------- Tombol remote ---------- */
  function dirOf(e) {
    return KEYMAP[e.key] || (e.key === undefined || e.key === 'Unidentified' ? CODEMAP[e.keyCode] : null) || null;
  }
  function isEnter(e) { return e.key === 'Enter' || e.keyCode === 13; }

  win.addEventListener('keydown', function (e) {
    if (!pointerOn) { return; }
    var dir = dirOf(e);
    if (dir) { e.preventDefault(); e.stopImmediatePropagation(); stepPointer(dir, e.repeat); return; }
    if (isEnter(e)) { e.preventDefault(); e.stopImmediatePropagation(); }
  }, true);

  win.addEventListener('keyup', function (e) {
    if (pointerOn && isEnter(e)) {
      e.preventDefault(); e.stopImmediatePropagation();
      clickAt(px, py);
    }
  }, true);

  win.addEventListener('keydown', function (e) {
    if (pointerOn || e.defaultPrevented || e.altKey || e.ctrlKey || e.metaKey) { return; }
    var a = doc.activeElement, dir = dirOf(e);
    if (dir) {
      if (a && a.tagName === 'IFRAME') { return; }
      if (isTextEntry(a) && keepInField(a, dir)) { return; }
      if (a && a.type === 'range' && (dir === 'left' || dir === 'right')) { return; }
      if (isMedia(a) && (dir === 'left' || dir === 'right')) {
        e.preventDefault(); seek(dir === 'left' ? -10 : 10); return;
      }
      e.preventDefault();
      var res = move(dir);
      if (res === 'none') {
        if (!scrollDir(dir, 0.75, a)) { setPointer(true); stepPointer(dir, false); }
      }
      return;
    }
    if (isEnter(e)) {
      if (!a || a === doc.body || a === root) { return; }
      if (isTextEntry(a)) { e.preventDefault(); if (!e.repeat) { showKeyboard(); } return; }
      if (isMedia(a)) { e.preventDefault(); if (!e.repeat) { togglePlay(a); } return; }
      if (isNativeActivating(a)) { return; }
      e.preventDefault();
      if (!e.repeat) { enterEl = a; }
    }
  }, false);

  win.addEventListener('keyup', function (e) {
    if (pointerOn || !isEnter(e)) { return; }
    var el = enterEl;
    enterEl = null;
    if (el && el === doc.activeElement && el.isConnected) { activate(el); }
  }, false);

  /* ---------- Fokus otomatis ---------- */
  function autoFocus() {
    if (pointerOn) { return; }
    var a = doc.activeElement;
    if ((a && a !== doc.body && a !== root) || (lastEl && lastEl.isConnected)) { return; }
    var items = collect();
    if (items.length) { var f = firstVisible(items); if (f) { focusEl(f); } }
  }

  try {
    new MutationObserver(function () {
      clearTimeout(moTimer);
      moTimer = setTimeout(autoFocus, 500);
    }).observe(doc.documentElement, { childList: true, subtree: true });
  } catch (e) { }

  win.__rc = {
    version: 1,
    togglePointer: function () { setPointer(!pointerOn); return pointerOn; },
    exitPointer: function () { if (pointerOn) { setPointer(false); return true; } return false; },
    scroll: function (dir) { return scrollDir(dir === 'up' ? 'up' : 'down', 0.8, current()); },
    seek: seek,
    media: media
  };

  setTimeout(autoFocus, 300);
  try {
    if (!sessionStorage.getItem('__rc_hint')) {
      sessionStorage.setItem('__rc_hint', '1');
      setTimeout(function () {
        toast('Remote: panah = pindah, OK = pilih, MENU = mode kursor, BACK = kembali', 5500);
      }, 600);
    }
  } catch (e) { }
})();"""
