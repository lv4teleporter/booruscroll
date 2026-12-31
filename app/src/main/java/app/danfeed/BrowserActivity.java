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
import android.os.SystemClock;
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
import android.webkit.WebResourceError;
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
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.Consumer;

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
    private TextView next, note;
    // Logging in with the app's own form: the site's page waits behind it, and only shows when it wants something from the reader.
    private LoginPanel panel;
    private boolean own, revealed, sent, checking, checkAgain, broken;
    private String fillScript, user, password; // forgotten as soon as they are sent
    private int attempt, sentAt;
    private long since;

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

        own = login && !signUp;
        if (login) fillScript = readAsset("fill.js");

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
                broken = false;
                if (signUp && url.equals(from.getLoginUrl())) { signUp = false; useOwn(true); }
                if (login && simple && !own) { view.setAlpha(0); simplify(loads, 0); }
            }
            @Override public void onPageCommitVisible(WebView view, String url) {
                if (own && sent && loads > sentAt) check(false); // no need to wait for its pictures
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (!request.isForMainFrame() || !own) return;
                broken = true;
                if (user != null || sent) refuse("Couldn’t reach " + site + ". Check your connection and try again.");
            }
            @Override public void onPageFinished(WebView view, String url) {
                // Any page after the first one: the login may have worked.
                if (closing || broken) return;
                if (own) { if (sent && loads > sentAt) check(true); }
                else if (login && loads > 1) lookForLogin(from, url, ok -> { if (ok) close(); });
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
        note = new TextView(this);
        note.setTextColor(ink);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        note.setPadding(dp(20), dp(10), dp(20), dp(14));
        note.setVisibility(View.GONE);
        sheet.addView(note, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        FrameLayout content = new FrameLayout(this);
        content.addView(web);
        if (login) {
            panel = new LoginPanel(this, site, from == Site.DANBOORU ? "Username or email" : "Username", back, bar, mix(back, ink, 0.2f), ink, dim, this::logIn, () -> useOwn(false));
            content.addView(panel);
        }
        sheet.addView(content, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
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
        if (login) cover(own);
        dragToClose(top);

        if (state == null) {
            scrim.setAlpha(0);
            sheet.setTranslationY(getResources().getDisplayMetrics().heightPixels);
            scrim.animate().alpha(1).setDuration(220);
            sheet.animate().translationY(0).setDuration(300).setInterpolator(new DecelerateInterpolator(2f)).withEndAction(() -> { if (own && !closing) panel.begin(); });
        }
        web.loadUrl(uri.toString());
    }

    /** Shows the app's form over the page, or the page itself. */
    private void cover(boolean on) {
        revealed = !on;
        panel.setVisibility(on ? View.VISIBLE : View.GONE);
        web.setFocusable(!on);
        web.setFocusableInTouchMode(!on);
        web.setImportantForAccessibility(on ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if (on) { note.setVisibility(View.GONE); next.setVisibility(View.GONE); web.setAlpha(1); }
    }
    /** Switches between the app's form and logging in on the site's page by hand. */
    private void useOwn(boolean on) {
        own = on;
        attempt++;
        user = password = null;
        sent = false;
        panel.setBusy(false);
        if (!on) panel.keyboard(false);
        cover(on);
        if (!on) { simple = true; web.setAlpha(0); simplify(loads, 0); }
        showTitle(web.getTitle());
    }
    private void logIn(String name, String secret) {
        user = name; password = secret;
        sent = false;
        since = 0;
        int now = ++attempt;
        Site from = Links.site(getIntent().getData());
        // Anything but a page with the form (after an error, or a login that went elsewhere) starts over.
        web.evaluateJavascript("!!document.querySelector('input[type=password]') || document.readyState !== 'complete'", ready -> {
            if (now != attempt || closing || isDestroyed()) return;
            boolean fresh = broken || web.getUrl() == null || !"true".equals(ready);
            if (fresh) web.loadUrl(from.getLoginUrl());
            web.postDelayed(() -> fill(now), fresh ? 400 : 0);
        });
    }
    private void fill(int now) {
        if (now != attempt || user == null || closing || isDestroyed()) return;
        web.evaluateJavascript(fillScript + "(" + JSONObject.quote(user) + "," + JSONObject.quote(password) + ")", answer -> {
            if (now != attempt || user == null || closing || isDestroyed()) return;
            String state = answer.replace("\"", "");
            long time = SystemClock.elapsedRealtime();
            if (state.equals("sent") || state.equals("back") || state.equals("left")) {
                Log.i("danfeed", "login|" + state);
                user = password = null;
                sent = true;
                sentAt = state.equals("sent") ? loads : loads - 1;
                cover(true);
                if (!state.equals("sent")) check(true);
                web.postDelayed(() -> { if (now == attempt && sent && !revealed && !closing) refuse(site + " is taking too long to answer. Try again."); }, 40000);
                return;
            }
            boolean waiting = state.equals("captcha") || state.equals("none");
            if (!waiting) since = 0; else if (since == 0) since = time;
            if (!revealed && (state.equals("terms") || waiting && time - since > 5000)) {
                Log.i("danfeed", "login|shows the page: " + state);
                reveal(state.equals("captcha") ? site + " wants to check that you’re human. Do that here, and you’ll be logged in." : site + " wants something from you first. Once that’s done, you’ll be logged in.", state.equals("captcha"));
            }
            web.postDelayed(() -> fill(now), 150);
        });
    }
    private void reveal(String why, boolean form) {
        cover(false);
        note.setText(why);
        note.setVisibility(View.VISIBLE);
        if (form) web.evaluateJavascript(formScript.replace("(%s,", "(false,false,'" + site + "',"), null);
    }
    private void refuse(String why) {
        attempt++;
        user = password = null;
        sent = false;
        cover(true);
        panel.fail(why, false);
    }
    /** The login was sent and another page came. */
    private void check(boolean last) {
        if (checking) { checkAgain |= last; return; }
        int now = attempt;
        checking = true;
        web.evaluateJavascript(READ_ANSWER, answer -> {
            if (closing || isDestroyed()) return;
            String said = "";
            boolean form = false;
            try { JSONArray read = new JSONArray(answer); form = read.getBoolean(0); said = read.getString(1); } catch (JSONException e) { /* still an empty page */ }
            if (now != attempt || form) {
                checking = false;
                boolean finished = last || checkAgain;
                checkAgain = false;
                if (now == attempt && finished) {
                    Log.i("danfeed", "login|came back|" + said);
                    refuse(said.isEmpty() ? site + " didn’t accept that login. Check your username and password." : site + " says: " + said);
                }
                return;
            }
            lookForLogin(Links.site(getIntent().getData()), web.getUrl(), ok -> {
                checking = false;
                boolean more = checkAgain;
                checkAgain = false;
                if (closing || isDestroyed()) return;
                if (ok) { panel.done(); close(); }
                else if (now != attempt) return;
                else if (more) check(true);
                else if (last && !revealed) reveal("You’re not logged in yet. If " + site + " asks for something here, like a code, finish it on this page.", false);
            });
        });
    }
    /** Is there a login form (again), and does the page say why? */
    private static final String READ_ANSWER = "(() => { const form = [...document.forms].some(f => f.querySelectorAll('input[type=password]').length === 1);"
        + "const said = !form ? '' : [...document.querySelectorAll('body *')].filter(e => !e.children.length && !/^(SCRIPT|STYLE|NOSCRIPT|OPTION|A)$/.test(e.tagName) && e.getClientRects().length)"
        + ".map(e => e.innerText.trim()).find(t => t.length > 5 && t.length < 200 && /incorrect|invalid|wrong|failed|denied|banned|too many|expired|captcha/i.test(t)) || ''; return [form, said]; })()";

    /** Gelbooru's key is read by its own page, where the login surely counts. The others are asked by the app. */
    private void lookForLogin(Site from, String url, Consumer<Boolean> done) {
        DanfeedApp app = (DanfeedApp) getApplication();
        if (from != Site.GELBOORU || url == null) { app.afterLoginPage(0, null, done); return; }
        Uri at = Uri.parse(url);
        StringBuilder cookies = new StringBuilder(); // only what they are called, for finding problems
        String all = CookieManager.getInstance().getCookie(url);
        if (all != null) for (String c : all.split(";")) cookies.append(' ').append(c.split("=")[0].trim());
        Log.i("danfeed", "login|at " + at.getPath() + (at.isHierarchical() ? " " + at.getQueryParameter("page") + " " + at.getQueryParameter("s") : "") + "|cookies:" + cookies);
        web.evaluateJavascript(READ_OPTIONS, answer -> {
            if (closing || isDestroyed()) return;
            try {
                JSONArray read = new JSONArray(answer);
                app.afterLoginPage(read.getInt(0), read.getString(1), done);
            } catch (JSONException e) {
                Log.i("danfeed", "login|the page couldn't read the options");
                app.afterLoginPage(0, null, done);
            }
        });
    }
    private static final String READ_OPTIONS = "(() => { try { const r = new XMLHttpRequest(); r.open('GET', '/index.php?page=account&s=options', false); r.send(); return [r.status, r.responseText]; } catch (e) { return null; } })()";

    /** Hides everything but the form as soon as it is there. The page stays invisible until then, but never for long. */
    private void simplify(int load, int tries) {
        web.postDelayed(() -> {
            if (closing || isDestroyed() || load != loads || !simple || own) return;
            web.evaluateJavascript(formScript.replace("(%s,", "(" + signUp + "," + (load > 1) + ",'" + site + "',"), answer -> {
                if (closing || isDestroyed() || load != loads || !simple || own) return;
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
        if (own) add(menu, "Use the site’s own page", () -> useOwn(false));
        else if (login) {
            if (!signUp) add(menu, "Use the app’s login", () -> useOwn(true));
            add(menu, simple ? "Show the full page" : "Show only the form", () -> showOnlyForm(!simple));
        }
        if (!own || revealed) add(menu, "Reload", web::reload);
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
        if (web != null && !closing && !own && web.canGoBack()) web.goBack(); else close();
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
