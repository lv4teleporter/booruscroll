package app.danfeed;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import app.danfeed.data.Site;
import org.json.JSONArray;
import org.json.JSONException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * The sites' own pages, in a sheet over the feed: the feed shows dimmed behind it, and the bar on top
 * (close, page title, menu) stays put. Close it with X, a swipe down on the bar, a tap above it, or Back.
 */
public class BrowserActivity extends Activity {
    private WebView web;
    private View scrim;
    private LinearLayout sheet;
    private TextView title;
    private ProgressBar progress;
    private boolean closing;
    private String site;
    private int loads;
    private boolean login, simple; // simple: show only the login or sign-up form
    private boolean signUp;
    private String formScript;
    private TextView next;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = getIntent().getData();
        if (uri == null || !Links.isBooru(uri)) { finish(); return; }
        site = Links.name(uri);
        login = simple = getIntent().getBooleanExtra("login", false);
        Site from = Links.site(uri);

        String saved;
        boolean light;
        try (Store store = new Store(getApplicationContext(), Site.DANBOORU.getDatabase())) {
            saved = store.get("app:color");
            light = "true".equals(store.get("app:light"));
        }
        int back = Color.parseColor(saved == null ? "#1b1c1f" : saved), ink = light ? 0xFF16181C : 0xFFF2F3F5;
        int bar = mix(back, ink, 0.09f), dim = mix(back, ink, 0.66f);
        signUp = uri.toString().equals(from.getSignUpUrl());
        if (login) formScript = readAsset("login.js") + "(%s,'" + css(back) + "','" + css(bar) + "','" + css(mix(back, ink, 0.2f)) + "','" + css(ink) + "','" + css(dim) + "','#1d9bf0')";

        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onReceivedTitle(WebView view, String text) { showTitle(text); }
            @Override public void onProgressChanged(WebView view, int percent) {
                progress.setProgress(percent);
                progress.setVisibility(percent < 100 ? View.VISIBLE : View.INVISIBLE);
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (!request.isForMainFrame() || Links.isBooru(request.getUrl())) return false;
                Links.openOutside(BrowserActivity.this, request.getUrl());
                return true;
            }
            @Override public void onPageStarted(WebView view, String url, Bitmap icon) {
                next.setVisibility(View.GONE);
                loads++;
                if (url.equals(from.getLoginUrl())) signUp = false;
                if (login && simple) { view.setAlpha(0); simplify(loads, 0); }
            }
            @Override public void onPageFinished(WebView view, String url) {
                // Any page after the first one: the login may have worked.
                if (login && loads > 1 && !closing) lookForLogin(from, url);
            }
        });

        title = new TextView(this);
        title.setTextColor(ink);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setText(site);
        TextView address = new TextView(this);
        address.setTextColor(dim);
        address.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        address.setSingleLine();
        address.setText(uri.getHost());
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setGravity(Gravity.CENTER_VERTICAL);
        words.addView(title);
        words.addView(address);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(bar);
        top.setPadding(dp(4), 0, dp(4), 0);
        top.addView(button(R.drawable.close, "Close page", ink, v -> close()), dp(48), dp(48));
        top.addView(words, new LinearLayout.LayoutParams(0, dp(56), 1));
        top.addView(button(R.drawable.more, "Page options", ink, this::showMenu), dp(48), dp(48));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(ColorStateList.valueOf(0xFF1D9BF0));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(bar));

        sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackgroundColor(bar);
        sheet.setClickable(true); // taps on the sheet don't reach the area behind it
        sheet.addView(top, LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        sheet.addView(progress, LinearLayout.LayoutParams.MATCH_PARENT, dp(3));
        sheet.addView(web, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        next = new TextView(this);
        next.setTextColor(back);
        next.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        next.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        next.setGravity(Gravity.CENTER);
        next.setBackgroundColor(ink);
        next.setVisibility(View.GONE);
        sheet.addView(next, LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        sheet.setClipToOutline(true);
        sheet.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight() + dp(18), dp(18)); // rounded at the top only
            }
        });

        scrim = new View(this);
        scrim.setBackgroundColor(0xA6000000);
        scrim.setContentDescription("Close page");
        scrim.setOnClickListener(v -> close());

        FrameLayout root = new FrameLayout(this);
        root.addView(scrim);
        FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        root.addView(sheet, place);
        SystemBars.listen(root, (l, t, r, b) -> {
            place.setMargins(l, t + dp(12), r, 0);
            sheet.setLayoutParams(place);
            sheet.setPadding(0, 0, 0, b);
        });
        SystemBars.setSheet(root, light);
        setContentView(root);
        dragToClose(top);

        if (state == null) {
            scrim.setAlpha(0);
            sheet.setTranslationY(getResources().getDisplayMetrics().heightPixels);
            scrim.animate().alpha(1).setDuration(220);
            sheet.animate().translationY(0).setDuration(300).setInterpolator(new DecelerateInterpolator(2f));
        }
        web.loadUrl(uri.toString());
    }

    /** Hides everything but the form as soon as it is there. The page stays invisible until then, but never for long. */
    /** Gelbooru's key is read by its own page, where the login surely counts. The others are asked by the app. */
    private void lookForLogin(Site from, String url) {
        DanfeedApp app = (DanfeedApp) getApplication();
        if (from != Site.GELBOORU) { app.afterLoginPage(0, null, this::close); return; }
        Uri at = Uri.parse(url);
        StringBuilder cookies = new StringBuilder(); // only what they are called, for finding problems
        String all = CookieManager.getInstance().getCookie(url);
        if (all != null) for (String c : all.split(";")) cookies.append(' ').append(c.split("=")[0].trim());
        Log.i("danfeed", "login|at " + at.getPath() + (at.isHierarchical() ? " " + at.getQueryParameter("page") + " " + at.getQueryParameter("s") : "") + "|cookies:" + cookies);
        web.evaluateJavascript(READ_OPTIONS, answer -> {
            if (closing || isDestroyed()) return;
            try {
                JSONArray read = new JSONArray(answer);
                app.afterLoginPage(read.getInt(0), read.getString(1), this::close);
            } catch (JSONException e) {
                Log.i("danfeed", "login|the page couldn't read the options");
                app.afterLoginPage(0, null, this::close);
            }
        });
    }
    private static final String READ_OPTIONS = "(() => { try { const r = new XMLHttpRequest(); r.open('GET', '/index.php?page=account&s=options', false); r.send(); return [r.status, r.responseText]; } catch (e) { return null; } })()";

    private void simplify(int load, int tries) {
        web.postDelayed(() -> {
            if (closing || isDestroyed() || load != loads || !simple) return;
            web.evaluateJavascript(formScript.replace("(%s,", "(" + signUp + "," + (load > 1) + ",'" + site + "',"), answer -> {
                if (closing || isDestroyed() || load != loads || !simple) return;
                boolean form = "\"form\"".equals(answer), none = "\"none\"".equals(answer);
                if (form || none || tries > 50) web.animate().alpha(1).setDuration(150);
                // Signed up, most likely: that doesn't always log in as well.
                if (none && load > 1 && signUp) offer("Go to the login", () -> web.loadUrl(Links.site(getIntent().getData()).getLoginUrl()));
                // The login came back. The site may say why somewhere on the page.
                if (form && load > 1 && !signUp) web.evaluateJavascript("[...document.querySelectorAll('.danfeed-note')].map(e => e.innerText.trim()).join(' / ').slice(0, 300)", said -> Log.i("danfeed", "login|came back|" + said));
                if (form && load > 1 && !signUp) offer("Not logged in? Show the full page", () -> showOnlyForm(false));
                if (!form && !none && tries < 200) simplify(load, tries + 1);
            });
        }, 120);
    }
    /** Without loading the page again: that could send a login a second time. */
    private void showOnlyForm(boolean on) {
        simple = on;
        next.setVisibility(View.GONE);
        if (on) simplify(loads, 0);
        else web.evaluateJavascript("document.getElementById('danfeed-style')?.remove()", null);
        web.setAlpha(1);
        showTitle(web.getTitle());
    }
    private void offer(String label, Runnable action) {
        next.setText(label);
        next.setOnClickListener(v -> { next.setVisibility(View.GONE); action.run(); });
        next.setVisibility(View.VISIBLE);
    }
    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] part = new byte[8192];
            for (int n; (n = in.read(part)) > 0; ) out.write(part, 0, n);
            return out.toString("UTF-8").trim();
        } catch (IOException e) { throw new IllegalStateException(e); }
    }
    private static String css(int color) { return String.format("#%06x", color & 0xFFFFFF); }

    private void showTitle(String text) {
        if (login && simple) { title.setText(signUp ? "Create a " + site + " account" : "Log in to " + site); return; }
        String clean = text == null ? "" : text.replaceFirst("\\s*[|-]\\s*(Danbooru|Gelbooru.*|Safebooru.*|e621)$", "").trim();
        title.setText(clean.isEmpty() || clean.matches("\\S+\\.\\S+/.*") ? site : clean); // an address isn't a title
    }

    private ImageButton button(int icon, String label, int tint, View.OnClickListener action) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(tint));
        b.setContentDescription(label);
        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        b.setBackgroundResource(ripple.resourceId);
        b.setOnClickListener(action);
        return b;
    }

    private void showMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor, Gravity.END);
        String url = web.getUrl() == null ? String.valueOf(getIntent().getData()) : web.getUrl();
        if (login) add(menu, simple ? "Show the full page" : "Show only the form", () -> showOnlyForm(!simple));
        add(menu, "Reload", web::reload);
        add(menu, "Open in browser", () -> Links.openOutside(this, Uri.parse(url)));
        add(menu, "Copy link", () -> getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(site + " link", url)));
        add(menu, "Share", () -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), null)));
        menu.show();
    }
    private static void add(PopupMenu menu, String label, Runnable action) {
        menu.getMenu().add(label).setOnMenuItemClickListener(item -> { action.run(); return true; });
    }

    /** Swiping down on the bar pulls the sheet with it. */
    private void dragToClose(View bar) {
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        float[] start = new float[1];
        VelocityTracker[] speed = new VelocityTracker[1];
        bar.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                start[0] = e.getRawY();
                speed[0] = VelocityTracker.obtain();
            }
            if (speed[0] == null || closing) return true;
            // Measured against the screen, as the bar itself moves.
            MotionEvent onScreen = MotionEvent.obtain(e);
            onScreen.setLocation(e.getRawX(), e.getRawY());
            speed[0].addMovement(onScreen);
            onScreen.recycle();
            float y = Math.max(0, e.getRawY() - start[0] - slop);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    sheet.setTranslationY(y);
                    scrim.setAlpha(1 - Math.min(1, y / Math.max(1, sheet.getHeight())));
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    speed[0].computeCurrentVelocity(1000);
                    boolean flung = y > 0 && speed[0].getYVelocity() > dp(900);
                    speed[0].recycle();
                    speed[0] = null;
                    if (e.getActionMasked() == MotionEvent.ACTION_UP && (y > dp(140) || flung)) close();
                    else {
                        sheet.animate().translationY(0).setDuration(180);
                        scrim.animate().alpha(1).setDuration(180);
                    }
                    break;
                default:
            }
            return true;
        });
    }

    private void close() {
        if (closing) return;
        closing = true;
        if (sheet == null || !ValueAnimator.areAnimatorsEnabled()) { leave(); return; }
        scrim.animate().alpha(0).setDuration(200);
        sheet.animate().translationY(sheet.getHeight() + dp(40)).setDuration(200).withEndAction(this::leave);
    }
    @SuppressWarnings("deprecation")
    private void leave() {
        finish();
        overridePendingTransition(0, 0);
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private static int mix(int from, int to, float amount) {
        return Color.rgb(Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * amount),
            Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * amount),
            Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * amount));
    }

    @Override public void onBackPressed() {
        if (web != null && !closing && web.canGoBack()) web.goBack(); else close();
    }

    @Override protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }

    @Override protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
