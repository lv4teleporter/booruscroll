package app.danfeed;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/** The app's own login form. It only asks; {@link BrowserActivity} hands what was typed to the site's page. */
final class LoginPanel extends ScrollView {
    interface Listener { void logIn(String name, String password); }
    private static final int ACCENT = 0xFF1D9BF0;
    private final EditText name, password;
    private final TextView problem, button;
    private final ProgressBar spinner;
    private final int ink, field, line;
    private final Listener listener;
    private boolean busy;

    LoginPanel(Context context, String site, String nameLabel, int back, int field, int line, int ink, int dim, Listener listener, Runnable onPage) {
        super(context);
        this.ink = ink; this.field = field; this.line = line; this.listener = listener;
        setBackgroundColor(back);
        setFillViewport(true);
        setClickable(true); // nothing reaches the page behind it
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(22), dp(24), dp(22), dp(24));
        addView(column);

        name = input(nameLabel, dim, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, EditorInfo.IME_ACTION_NEXT);
        name.setAutofillHints(View.AUTOFILL_HINT_USERNAME);
        column.addView(name, row(0));

        password = input("Password", dim, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_GO);
        password.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
        password.setPadding(dp(18), 0, dp(76), 0);
        password.setOnEditorActionListener((v, action, key) -> { send(); return true; });
        TextView peek = text(15, ACCENT, true);
        peek.setText("Show");
        peek.setContentDescription("Show password");
        peek.setGravity(Gravity.CENTER);
        peek.setOnClickListener(v -> {
            boolean hide = password.getTransformationMethod() == null;
            int at = password.getSelectionEnd();
            password.setTransformationMethod(hide ? PasswordTransformationMethod.getInstance() : null);
            password.setSelection(at);
            peek.setText(hide ? "Show" : "Hide");
            peek.setContentDescription(hide ? "Show password" : "Hide password");
        });
        FrameLayout secret = new FrameLayout(context);
        secret.addView(password, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(56)));
        secret.addView(peek, new FrameLayout.LayoutParams(dp(72), dp(56), Gravity.END));
        column.addView(secret, row(12));

        problem = text(15, ink, false);
        problem.setPadding(dp(16), dp(12), dp(16), dp(12));
        problem.setBackground(shape(0x33F4212E, 0xFFF4212E, 14));
        problem.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        problem.setVisibility(GONE);
        column.addView(problem, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        ((LinearLayout.LayoutParams) problem.getLayoutParams()).topMargin = dp(12);

        button = text(16, back, true);
        button.setGravity(Gravity.CENTER);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44808080), shape(ink, 0, 28), null));
        button.setOnClickListener(v -> send());
        spinner = new ProgressBar(context);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(back));
        FrameLayout action = new FrameLayout(context);
        action.addView(button, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(52)));
        FrameLayout.LayoutParams left = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER_VERTICAL);
        left.leftMargin = dp(20);
        action.addView(spinner, left);
        column.addView(action, row(20));

        TextView about = text(14, dim, false);
        about.setText("Your password goes straight to " + site + ". " + BuildConfig.NAME + " doesn’t save it.");
        about.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams below = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        below.topMargin = dp(18);
        column.addView(about, below);
        TextView page = text(15, ACCENT, false);
        page.setText("Use " + site + "’s own page instead");
        page.setGravity(Gravity.CENTER);
        page.setOnClickListener(v -> onPage.run());
        column.addView(page, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        setBusy(false);
    }

    private void send() {
        if (busy) return;
        String who = name.getText().toString().trim(), secret = password.getText().toString();
        if (who.isEmpty() || secret.isEmpty()) {
            fail(who.isEmpty() ? "Type your username first." : "Type your password first.", who.isEmpty());
            return;
        }
        keyboard(false);
        problem.setVisibility(GONE);
        setBusy(true);
        listener.logIn(who, secret);
    }
    void setBusy(boolean on) {
        busy = on;
        button.setText(on ? "Logging in…" : "Log in");
        button.setAlpha(on ? .7f : 1);
        spinner.setVisibility(on ? VISIBLE : GONE);
        name.setEnabled(!on);
        password.setEnabled(!on);
    }
    void done() { button.setText("You’re logged in"); button.setAlpha(1); spinner.setVisibility(GONE); }
    /** Back to typing. What was typed stays, as most mistakes are small ones. */
    void fail(String why, boolean atName) {
        setBusy(false);
        problem.setText(why);
        problem.setVisibility(VISIBLE);
        EditText at = atName ? name : password;
        at.requestFocus();
        at.setSelection(at.length());
    }
    void begin() { name.requestFocus(); keyboard(true); }
    void keyboard(boolean show) {
        InputMethodManager keys = getContext().getSystemService(InputMethodManager.class);
        if (show) keys.showSoftInput(name, 0); else keys.hideSoftInputFromWindow(getWindowToken(), 0);
    }

    private EditText input(String label, int dim, int type, int action) {
        EditText e = new EditText(getContext());
        e.setInputType(type);
        e.setTypeface(Typeface.DEFAULT); // password fields come in another one
        e.setImeOptions(action | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        e.setSingleLine();
        if ((type & InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0 && action == EditorInfo.IME_ACTION_GO) e.setTransformationMethod(PasswordTransformationMethod.getInstance());
        e.setHint(label);
        e.setHintTextColor(dim);
        e.setTextColor(ink);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        e.setPadding(dp(18), 0, dp(18), 0);
        e.setBackground(shape(field, line, 14));
        e.setOnFocusChangeListener((v, on) -> v.setBackground(shape(field, on ? ACCENT : line, 14)));
        return e;
    }
    private TextView text(int size, int color, boolean strong) {
        TextView t = new TextView(getContext());
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        if (strong) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }
    private GradientDrawable shape(int fill, int edge, int round) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(round));
        if (edge != 0) d.setStroke(dp(1), edge);
        return d;
    }
    private LinearLayout.LayoutParams row(int above) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        p.topMargin = dp(above);
        return p;
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
}
