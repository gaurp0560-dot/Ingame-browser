package dev.levibrowser;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayInputStream;
import java.util.Locale;

/** Floating in-game browser: drag the top-left grip to move, drag the bottom-right corner to resize. */
public final class BrowserOverlay {
    private static java.lang.ref.WeakReference<Activity> last;

    /** Called repeatedly by the native side; attaches once per Activity. */
    public static synchronized void start(final Activity act) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;
        if (last != null && last.get() == act) return;
        last = new java.lang.ref.WeakReference<Activity>(act);
        act.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    new BrowserOverlay(act).build();
                    android.util.Log.i("LeviBrowser", "overlay attached to " + act.getClass().getName());
                } catch (Throwable t) {
                    android.util.Log.e("LeviBrowser", "build failed", t);
                    synchronized (BrowserOverlay.class) { last = null; }
                }
            }
        });
    }

    private final Activity act;
    private final SharedPreferences prefs;
    private final float density;

    private FrameLayout panel;
    private WebView web;
    private EditText urlBox;
    private TextView fab;
    private int px, py, pw, ph; // panel position and size (pixels)
    private int fx, fy;         // floating button position (pixels)
    private boolean visible;
    private volatile boolean adblock = true;
    private TextView abBtn;

    private BrowserOverlay(Activity a) {
        act = a;
        prefs = a.getSharedPreferences("levibrowser", Context.MODE_PRIVATE);
        density = a.getResources().getDisplayMetrics().density;
    }

    private int dp(int v) { return Math.round(v * density); }
    private int screenW() { return act.getResources().getDisplayMetrics().widthPixels; }
    private int screenH() { return act.getResources().getDisplayMetrics().heightPixels; }

    private TextView button(String label) {
        TextView t = new TextView(act);
        t.setText(label);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setMinWidth(dp(40));
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
        t.setPadding(dp(6), 0, dp(6), 0);
        return t;
    }

    private void build() {
        ViewGroup content = (ViewGroup) act.findViewById(android.R.id.content);
        int sw = screenW(), sh = screenH();

        pw = prefs.getInt("w", Math.min((int) (sw * 0.6f), dp(420)));
        ph = prefs.getInt("h", Math.min((int) (sh * 0.7f), dp(300)));
        px = prefs.getInt("x", (sw - pw) / 2);
        py = prefs.getInt("y", dp(40));
        fx = prefs.getInt("fx", dp(8));
        fy = prefs.getInt("fy", dp(120));
        visible = prefs.getBoolean("visible", false);
        String home = prefs.getString("url", "https://www.google.com");
        adblock = prefs.getBoolean("adblock", true);

        // ---- panel ----
        panel = new FrameLayout(act);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1E1E1E);
        bg.setCornerRadius(dp(8));
        bg.setStroke(dp(1), 0xFF555555);
        panel.setBackground(bg);
        panel.setClickable(true);
        panel.setElevation(dp(8));

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        panel.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- top bar ----
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF2B2B2B);
        col.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));

        TextView grip = button("\u2261");
        TextView back = button("<");
        TextView fwd = button(">");
        TextView go = button("Go");
        TextView hide = button("X");
        abBtn = button("AB");
        abBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        refreshAdButton();

        urlBox = new EditText(act);
        urlBox.setSingleLine(true);
        urlBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        urlBox.setTextColor(Color.WHITE);
        urlBox.setHint("Search or URL");
        urlBox.setHintTextColor(0xFF888888);
        urlBox.setBackgroundColor(0xFF3A3A3A);
        urlBox.setPadding(dp(8), 0, dp(8), 0);
        urlBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlBox.setImeOptions(EditorInfo.IME_ACTION_GO
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        urlBox.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent ev) {
                navigate(v.getText().toString());
                return true;
            }
        });

        bar.addView(grip);
        bar.addView(back);
        bar.addView(fwd);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(0, dp(32), 1f);
        ulp.setMargins(dp(4), 0, dp(4), 0);
        bar.addView(urlBox, ulp);
        bar.addView(go);
        bar.addView(abBtn);
        bar.addView(hide);

        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (web.canGoBack()) web.goBack(); }
        });
        fwd.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (web.canGoForward()) web.goForward(); }
        });
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { navigate(urlBox.getText().toString()); }
        });
        abBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                adblock = !adblock;
                prefs.edit().putBoolean("adblock", adblock).apply();
                refreshAdButton();
                web.reload();
            }
        });
        hide.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setVisible(false); }
        });

        // ---- web view ----
        web = new WebView(act);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (adblock && isAdRequest(request.getUrl())) {
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url != null && !urlBox.hasFocus()) urlBox.setText(url);
                if (adblock) view.evaluateJavascript(ADBLOCK_JS, null);
                save();
            }
        });
        col.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- resize handle (bottom-right corner) ----
        TextView handle = new TextView(act);
        handle.setText("\u25E2");
        handle.setGravity(Gravity.CENTER);
        handle.setTextColor(Color.WHITE);
        GradientDrawable hbg = new GradientDrawable();
        hbg.setColor(0x88000000);
        hbg.setCornerRadius(dp(6));
        handle.setBackground(hbg);
        panel.addView(handle, new FrameLayout.LayoutParams(
                dp(32), dp(32), Gravity.BOTTOM | Gravity.END));

        // drag to move
        grip.setOnTouchListener(new View.OnTouchListener() {
            float ox, oy;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        ox = px - e.getRawX();
                        oy = py - e.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        px = (int) (e.getRawX() + ox);
                        py = (int) (e.getRawY() + oy);
                        applyPanel();
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        save();
                        return true;
                }
                return false;
            }
        });

        // drag to resize
        handle.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy;
            int w0, h0;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX();
                        sy = e.getRawY();
                        w0 = pw;
                        h0 = ph;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        pw = w0 + (int) (e.getRawX() - sx);
                        ph = h0 + (int) (e.getRawY() - sy);
                        applyPanel();
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        save();
                        return true;
                }
                return false;
            }
        });

        // ---- floating toggle button ----
        fab = new TextView(act);
        fab.setText("WWW");
        fab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        fab.setGravity(Gravity.CENTER);
        fab.setTextColor(Color.WHITE);
        GradientDrawable fbg = new GradientDrawable();
        fbg.setShape(GradientDrawable.OVAL);
        fbg.setColor(0xCC2B6CB0);
        fab.setBackground(fbg);
        fab.setElevation(dp(10));
        fab.setOnTouchListener(new View.OnTouchListener() {
            float ox, oy;
            boolean moved;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        ox = fx - e.getRawX();
                        oy = fy - e.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float nx = e.getRawX() + ox, ny = e.getRawY() + oy;
                        if (!moved && Math.abs(nx - fx) + Math.abs(ny - fy) > dp(6)) moved = true;
                        if (moved) {
                            fx = (int) nx;
                            fy = (int) ny;
                            applyFab();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) setVisible(!visible); else save();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        save();
                        return true;
                }
                return false;
            }
        });

        content.addView(panel, new FrameLayout.LayoutParams(pw, ph));
        content.addView(fab, new FrameLayout.LayoutParams(dp(44), dp(44)));
        applyPanel();
        applyFab();
        panel.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (!visible) web.onPause();
        web.loadUrl(home);
    }

    // ------------------------------------------------------------------ ad blocking

    private static final String[] AD_HOSTS = {
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "2mdn.net", "adnxs.com", "adsrvr.org", "criteo.com", "criteo.net", "taboola.com", "outbrain.com",
        "pubmatic.com", "rubiconproject.com", "openx.net", "moatads.com", "amazon-adsystem.com",
        "adform.net", "popads.net", "exoclick.com", "mgid.com", "propellerads.com", "adcolony.com",
        "applovin.com", "smaato.net", "inmobi.com", "chartboost.com", "scorecardresearch.com",
        "ads.youtube.com", "adsafeprotected.com", "casalemedia.com", "yieldmo.com", "media.net"
    };

    /** Hides common ad boxes on every site, and skips video ads on YouTube. */
    private static final String ADBLOCK_JS =
        "(function(){"
        + "if(window.__lbAd)return;window.__lbAd=1;"
        + "var sel=['ins.adsbygoogle','.adsbygoogle','[id^=google_ads]','[id^=div-gpt-ad]',"
        + "'iframe[src*=doubleclick]','iframe[src*=googlesyndication]',"
        + "'#masthead-ad','#player-ads','ytd-ad-slot-renderer','ytd-in-feed-ad-layout-renderer',"
        + "'ytd-display-ad-renderer','ytd-promoted-sparkles-web-renderer','ytd-banner-promo-renderer',"
        + "'ytd-statement-banner-renderer','.ytp-ad-overlay-container','.ytp-ad-module',"
        + "'ytm-promoted-sparkles-web-renderer','ytm-companion-ad-renderer','ad-slot-renderer',"
        + "'ytm-promoted-video-renderer','.video-ads'].join(',');"
        + "var st=document.createElement('style');st.textContent=sel+'{display:none!important}';"
        + "(document.head||document.documentElement).appendChild(st);"
        + "if(location.hostname.indexOf('youtube.com')<0)return;"
        + "var mutedByUs=false;"
        + "setInterval(function(){try{"
        + "var v=document.querySelector('video');"
        + "var ad=document.querySelector('.html5-video-player.ad-showing');"
        + "if(ad&&v){"
        + "if(!mutedByUs&&!v.muted){v.muted=true;mutedByUs=true;}"
        + "if(isFinite(v.duration)&&v.duration>0){v.currentTime=v.duration;}"
        + "var b=document.querySelector('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button');"
        + "if(b)b.click();"
        + "}else if(mutedByUs&&v){v.muted=false;mutedByUs=false;}"
        + "}catch(e){}},250);"
        + "})();";

    private static boolean isAdRequest(android.net.Uri u) {
        if (u == null) return false;
        String host = u.getHost();
        if (host == null) return false;
        host = host.toLowerCase(Locale.ROOT);
        for (String d : AD_HOSTS) {
            if (host.equals(d) || host.endsWith("." + d)) return true;
        }
        if (host.endsWith("youtube.com")) {
            String path = u.getPath();
            if (path != null && (path.startsWith("/pagead/") || path.startsWith("/api/stats/ads")
                    || path.startsWith("/ptracking"))) return true;
        }
        return false;
    }

    private void refreshAdButton() {
        abBtn.setTextColor(adblock ? 0xFF4CAF50 : 0xFF888888);
    }

    private void applyPanel() {
        int sw = screenW(), sh = screenH();
        pw = Math.max(dp(300), Math.min(pw, sw));
        ph = Math.max(dp(160), Math.min(ph, sh));
        px = Math.max(0, Math.min(px, sw - pw));
        py = Math.max(0, Math.min(py, sh - ph));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panel.getLayoutParams();
        lp.width = pw;
        lp.height = ph;
        lp.leftMargin = px;
        lp.topMargin = py;
        lp.gravity = Gravity.TOP | Gravity.START;
        panel.setLayoutParams(lp);
    }

    private void applyFab() {
        int size = dp(44);
        fx = Math.max(0, Math.min(fx, screenW() - size));
        fy = Math.max(0, Math.min(fy, screenH() - size));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fab.getLayoutParams();
        lp.leftMargin = fx;
        lp.topMargin = fy;
        lp.gravity = Gravity.TOP | Gravity.START;
        fab.setLayoutParams(lp);
    }

    private void setVisible(boolean v) {
        visible = v;
        panel.setVisibility(v ? View.VISIBLE : View.GONE);
        if (v) {
            applyPanel();
            web.onResume();
        } else {
            web.onPause();
            hideKeyboard();
        }
        save();
    }

    private void navigate(String in) {
        in = in.trim();
        if (in.isEmpty()) return;
        String u;
        if (in.startsWith("http://") || in.startsWith("https://")) {
            u = in;
        } else if (in.indexOf(' ') < 0 && in.indexOf('.') > 0) {
            u = "https://" + in;
        } else {
            try {
                u = "https://www.google.com/search?q=" + java.net.URLEncoder.encode(in, "UTF-8");
            } catch (Exception ex) {
                return;
            }
        }
        web.loadUrl(u);
        hideKeyboard();
        web.requestFocus();
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(urlBox.getWindowToken(), 0);
    }

    private void save() {
        String cur = web != null ? web.getUrl() : null;
        SharedPreferences.Editor ed = prefs.edit()
                .putInt("x", px).putInt("y", py).putInt("w", pw).putInt("h", ph)
                .putInt("fx", fx).putInt("fy", fy)
                .putBoolean("visible", visible);
        if (cur != null) ed.putString("url", cur);
        ed.apply();
    }
}
