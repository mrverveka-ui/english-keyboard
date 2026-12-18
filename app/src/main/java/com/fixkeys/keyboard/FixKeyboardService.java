package com.fixkeys.keyboard;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** English keyboard with a "Fix English" button that corrects the text in the current field. */
public class FixKeyboardService extends InputMethodService {

    private static final int SHIFT_OFF = 0;
    private static final int SHIFT_ONCE = 1;
    private static final int SHIFT_LOCK = 2;

    private static final int BG = Color.parseColor("#202124");
    private static final int KEY = Color.parseColor("#3C4043");
    private static final int KEY_SPECIAL = Color.parseColor("#2D3034");
    private static final int KEY_PRESSED = Color.parseColor("#5F6368");
    private static final int ACCENT = Color.parseColor("#1A73E8");
    private static final int ACCENT_PRESSED = Color.parseColor("#4A90F0");
    private static final int TEXT = Color.WHITE;
    private static final int TEXT_DIM = Color.parseColor("#BDC1C6");

    private static final String[] LETTER_ROWS = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
    private static final String[] SYMBOL_ROWS = {"1234567890", "@#$%&-+()/", "*\"':;!?"};

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final List<TextView> letterKeys = new ArrayList<>();

    private LinearLayout keysContainer;
    private TextView fixButton;
    private TextView undoButton;
    private TextView variantsButton;
    private LinearLayout variantsPanel;
    private TextView status;
    private TextView shiftKey;

    private boolean symbols;
    private int shiftState = SHIFT_OFF;
    private boolean autoShift;
    private boolean busy;
    private boolean passwordField;
    private String lastOriginal;
    private String lastFixed;

    private final Runnable repeatDelete = new Runnable() {
        @Override
        public void run() {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
            main.postDelayed(this, 50);
        }
    };

    // ---------- lifecycle ----------

    @Override
    public View onCreateInputView() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(3), dp(4), dp(3), dp(6));

        root.addView(buildTopBar());

        variantsPanel = new LinearLayout(this);
        variantsPanel.setOrientation(LinearLayout.VERTICAL);
        variantsPanel.setVisibility(View.GONE);
        root.addView(variantsPanel);

        keysContainer = new LinearLayout(this);
        keysContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(keysContainer);
        buildKeys();
        return root;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        passwordField = isPassword(info);
        if (symbols) {
            symbols = false;
            buildKeys();
        }
        shiftState = SHIFT_OFF;
        autoShift = false;
        clearUndo();
        hideVariants();
        setStatus(passwordField ? "Off in password fields" : "");
        updateFixButton();
        updateAutoShift();
        updateShiftUi();
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd,
                                  int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd,
                candidatesStart, candidatesEnd);
        updateAutoShift();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        main.removeCallbacks(repeatDelete);
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        network.shutdownNow();
        super.onDestroy();
    }

    // ---------- views ----------

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        fixButton = makeKey("✓ Fix English", 15, ACCENT, ACCENT_PRESSED);
        fixButton.setTypeface(Typeface.DEFAULT_BOLD);
        fixButton.setPadding(dp(10), 0, dp(10), 0);
        fixButton.setOnClickListener(v -> {
            tap(v);
            fixText();
        });
        bar.addView(fixButton, barParams(LinearLayout.LayoutParams.WRAP_CONTENT, 0));

        variantsButton = makeKey("Variants", 14, KEY_SPECIAL, KEY_PRESSED);
        variantsButton.setPadding(dp(10), 0, dp(10), 0);
        variantsButton.setOnClickListener(v -> {
            tap(v);
            requestVariants();
        });
        bar.addView(variantsButton, barParams(LinearLayout.LayoutParams.WRAP_CONTENT, 0));

        status = new TextView(this);
        status.setTextColor(TEXT_DIM);
        status.setTextSize(13);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setPadding(dp(6), 0, dp(4), 0);
        bar.addView(status, barParams(0, 1));

        undoButton = makeKey("Undo", 14, KEY_SPECIAL, KEY_PRESSED);
        undoButton.setPadding(dp(10), 0, dp(10), 0);
        undoButton.setVisibility(View.GONE);
        undoButton.setOnClickListener(v -> {
            tap(v);
            undoFix();
        });
        bar.addView(undoButton, barParams(LinearLayout.LayoutParams.WRAP_CONTENT, 0));
        return bar;
    }

    private LinearLayout.LayoutParams barParams(int width, float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, dp(38), weight);
        p.setMargins(dp(3), dp(2), dp(3), dp(4));
        return p;
    }

    private void buildKeys() {
        keysContainer.removeAllViews();
        letterKeys.clear();
        shiftKey = null;
        String[] rows = symbols ? SYMBOL_ROWS : LETTER_ROWS;

        keysContainer.addView(charRow(rows[0], 0f));
        keysContainer.addView(charRow(rows[1], symbols ? 0f : 0.5f));

        LinearLayout third = newRow();
        if (symbols) {
            addSpacer(third, 0.25f);
        } else {
            shiftKey = makeKey("⇧", 22, KEY_SPECIAL, KEY_PRESSED);
            shiftKey.setOnClickListener(v -> {
                tap(v);
                onShift();
            });
            addKey(third, shiftKey, 1.5f);
        }
        addCharKeys(third, rows[2]);
        if (symbols) {
            addSpacer(third, 0.25f);
        }
        TextView delete = makeKey("⌫", 22, KEY_SPECIAL, KEY_PRESSED);
        delete.setOnTouchListener(this::onDeleteTouch);
        addKey(third, delete, 1.5f);
        keysContainer.addView(third);

        keysContainer.addView(bottomRow());
        updateShiftUi();
    }

    private LinearLayout charRow(String chars, float sidePadding) {
        LinearLayout row = newRow();
        if (sidePadding > 0) {
            addSpacer(row, sidePadding);
        }
        addCharKeys(row, chars);
        if (sidePadding > 0) {
            addSpacer(row, sidePadding);
        }
        return row;
    }

    private void addCharKeys(LinearLayout row, String chars) {
        for (int i = 0; i < chars.length(); i++) {
            final String ch = String.valueOf(chars.charAt(i));
            TextView key = makeKey(ch, 22, KEY, KEY_PRESSED);
            key.setOnClickListener(v -> {
                tap(v);
                onChar(((TextView) v).getText().toString());
            });
            if (!symbols) {
                letterKeys.add(key);
            }
            addKey(row, key, 1f);
        }
    }

    private LinearLayout bottomRow() {
        LinearLayout row = newRow();

        TextView mode = makeKey(symbols ? "ABC" : "?123", 15, KEY_SPECIAL, KEY_PRESSED);
        mode.setOnClickListener(v -> {
            tap(v);
            symbols = !symbols;
            buildKeys();
        });
        addKey(row, mode, 1.5f);

        TextView globe = makeKey("🌐", 18, KEY_SPECIAL, KEY_PRESSED);
        globe.setOnClickListener(v -> {
            tap(v);
            InputMethodManager imm =
                    (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showInputMethodPicker();
            }
        });
        addKey(row, globe, 1f);

        addFixedKey(row, ",", 1f);

        TextView space = makeKey("English", 13, KEY, KEY_PRESSED);
        space.setTextColor(TEXT_DIM);
        space.setOnClickListener(v -> {
            tap(v);
            onChar(" ");
        });
        addKey(row, space, 4f);

        addFixedKey(row, ".", 1f);

        TextView enter = makeKey("⏎", 22, ACCENT, ACCENT_PRESSED);
        enter.setOnClickListener(v -> {
            tap(v);
            onEnter();
        });
        addKey(row, enter, 1.5f);
        return row;
    }

    private void addFixedKey(LinearLayout row, final String ch, float weight) {
        TextView key = makeKey(ch, 22, KEY_SPECIAL, KEY_PRESSED);
        key.setOnClickListener(v -> {
            tap(v);
            onChar(ch);
        });
        addKey(row, key, weight);
    }

    private LinearLayout newRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private void addKey(LinearLayout row, View key, float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(50), weight);
        p.setMargins(dp(3), dp(4), dp(3), dp(4));
        row.addView(key, p);
    }

    private void addSpacer(LinearLayout row, float weight) {
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, weight));
    }

    private TextView makeKey(String label, int sp, int color, int pressedColor) {
        TextView key = new TextView(this);
        key.setText(label);
        key.setTextSize(sp);
        key.setTextColor(TEXT);
        key.setGravity(Gravity.CENTER);
        key.setSingleLine(true);
        key.setBackground(keyBackground(color, pressedColor));
        key.setClickable(true);
        return key;
    }

    private Drawable keyBackground(int color, int pressedColor) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, rounded(pressedColor));
        states.addState(new int[]{}, rounded(color));
        return states;
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(7));
        return d;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void tap(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }

    // ---------- typing ----------

    private void onChar(String ch) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            return;
        }
        ic.commitText(ch, 1);
        clearUndo();
        if (shiftState == SHIFT_ONCE) {
            shiftState = SHIFT_OFF;
            autoShift = false;
        }
        updateAutoShift();
        updateShiftUi();
    }

    private void onEnter() {
        InputConnection ic = getCurrentInputConnection();
        EditorInfo info = getCurrentInputEditorInfo();
        if (ic == null) {
            return;
        }
        int action = info == null ? EditorInfo.IME_ACTION_NONE
                : info.imeOptions & EditorInfo.IME_MASK_ACTION;
        boolean noEnterAction = info == null
                || (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        if (!noEnterAction && action != EditorInfo.IME_ACTION_NONE
                && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action);
        } else {
            ic.commitText("\n", 1);
        }
        clearUndo();
        updateAutoShift();
    }

    private boolean onDeleteTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                v.setPressed(true);
                tap(v);
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
                clearUndo();
                main.postDelayed(repeatDelete, 400);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                v.setPressed(false);
                main.removeCallbacks(repeatDelete);
                updateAutoShift();
                return true;
            default:
                return true;
        }
    }

    private void onShift() {
        autoShift = false;
        shiftState = shiftState == SHIFT_OFF ? SHIFT_ONCE
                : shiftState == SHIFT_ONCE ? SHIFT_LOCK : SHIFT_OFF;
        updateShiftUi();
    }

    /** Turns shift on by itself at the start of a sentence, when the text field asks for it. */
    private void updateAutoShift() {
        if (shiftState == SHIFT_LOCK || (shiftState == SHIFT_ONCE && !autoShift)) {
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        EditorInfo info = getCurrentInputEditorInfo();
        int caps = 0;
        if (ic != null && info != null && info.inputType != InputType.TYPE_NULL) {
            caps = ic.getCursorCapsMode(info.inputType);
        }
        int wanted = caps != 0 ? SHIFT_ONCE : SHIFT_OFF;
        autoShift = caps != 0;
        if (wanted != shiftState) {
            shiftState = wanted;
            updateShiftUi();
        }
    }

    private void updateShiftUi() {
        boolean upper = shiftState != SHIFT_OFF;
        for (TextView key : letterKeys) {
            String s = key.getText().toString();
            key.setText(upper ? s.toUpperCase() : s.toLowerCase());
        }
        if (shiftKey != null) {
            shiftKey.setText(shiftState == SHIFT_LOCK ? "⇪" : "⇧");
            shiftKey.setTextColor(upper ? ACCENT_PRESSED : TEXT);
        }
    }

    // ---------- fixing ----------

    private void fixText() {
        if (busy || passwordField) {
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            return;
        }
        final String original = readTarget(ic);
        if (original == null || original.trim().isEmpty()) {
            setStatus("Nothing to fix");
            return;
        }
        if (original.length() > GrammarClient.MAX_CHARS) {
            setStatus("Text is too long");
            return;
        }
        busy = true;
        updateFixButton();
        setStatus("Checking…");
        network.execute(() -> {
            GrammarClient.Result result = null;
            try {
                result = GrammarClient.fix(original);
            } catch (Exception ignored) {
                // reported below as "no internet"
            }
            final GrammarClient.Result done = result;
            main.post(() -> onFixResult(original, done));
        });
    }

    private void onFixResult(String original, GrammarClient.Result result) {
        busy = false;
        updateFixButton();
        if (result == null) {
            setStatus("No internet, try again");
            return;
        }
        if (result.fixes == 0 || result.text.equals(original)) {
            setStatus("No mistakes ✓");
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || !original.equals(readTarget(ic))) {
            setStatus("Text changed, tap again");
            return;
        }
        replaceTarget(ic, result.text);
        lastOriginal = original;
        lastFixed = result.text;
        undoButton.setVisibility(View.VISIBLE);
        setStatus("Fixed: " + result.fixes);
    }

    private void undoFix() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || lastFixed == null) {
            clearUndo();
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(lastFixed.length(), 0);
        if (before != null && before.toString().equals(lastFixed)) {
            ic.beginBatchEdit();
            ic.deleteSurroundingText(lastFixed.length(), 0);
            ic.commitText(lastOriginal, 1);
            ic.endBatchEdit();
            setStatus("Undone");
        }
        clearUndo();
    }

    /** The text to fix: the selection if there is one, otherwise the whole field. */
    private String readTarget(InputConnection ic) {
        CharSequence selected = ic.getSelectedText(0);
        if (!TextUtils.isEmpty(selected)) {
            return selected.toString();
        }
        CharSequence before = ic.getTextBeforeCursor(GrammarClient.MAX_CHARS + 1, 0);
        CharSequence after = ic.getTextAfterCursor(GrammarClient.MAX_CHARS + 1, 0);
        return (before == null ? "" : before.toString()) + (after == null ? "" : after.toString());
    }

    private void replaceTarget(InputConnection ic, String text) {
        ic.beginBatchEdit();
        if (TextUtils.isEmpty(ic.getSelectedText(0))) {
            CharSequence before = ic.getTextBeforeCursor(GrammarClient.MAX_CHARS + 1, 0);
            CharSequence after = ic.getTextAfterCursor(GrammarClient.MAX_CHARS + 1, 0);
            ic.deleteSurroundingText(before == null ? 0 : before.length(),
                    after == null ? 0 : after.length());
        }
        ic.commitText(text, 1); // with a selection this replaces the selected text
        ic.endBatchEdit();
    }

    // ---------- variants ----------

    private void requestVariants() {
        if (busy || passwordField) {
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            return;
        }
        final String original = readTarget(ic);
        if (original == null || original.trim().isEmpty()) {
            setStatus("Nothing to rewrite");
            return;
        }
        if (original.length() > RephraseClient.MAX_CHARS) {
            setStatus("Too long: select a part");
            return;
        }
        final String key = getSharedPreferences(RephraseClient.PREFS, MODE_PRIVATE)
                .getString(RephraseClient.PREF_GEMINI_KEY, "");
        busy = true;
        updateFixButton();
        setStatus("Thinking\u2026");
        network.execute(() -> {
            List<String> variants = null;
            boolean limit = false;
            try {
                variants = RephraseClient.variants(original, key);
            } catch (RephraseClient.LimitException e) {
                limit = true;
            } catch (Exception ignored) {
                // reported below as "service is busy"
            }
            final List<String> done = variants;
            final boolean limited = limit;
            main.post(() -> onVariantsResult(original, done, limited));
        });
    }

    private void onVariantsResult(String original, List<String> variants, boolean limited) {
        busy = false;
        updateFixButton();
        if (variants == null) {
            setStatus(limited ? "Free limit: wait 45 s" : "Service is busy, try later");
            return;
        }
        variantsPanel.removeAllViews();
        for (final String variant : variants) {
            TextView item = makeKey(variant, 15, KEY_SPECIAL, KEY_PRESSED);
            item.setSingleLine(false);
            item.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            item.setPadding(dp(12), dp(9), dp(12), dp(9));
            item.setOnClickListener(v -> {
                tap(v);
                applyVariant(original, variant);
            });
            variantsPanel.addView(item, panelParams());
        }
        TextView back = makeKey("\u2328 Back to keys", 14, KEY, KEY_PRESSED);
        back.setPadding(0, dp(10), 0, dp(10));
        back.setOnClickListener(v -> {
            tap(v);
            hideVariants();
            setStatus("");
        });
        variantsPanel.addView(back, panelParams());
        variantsPanel.setVisibility(View.VISIBLE);
        keysContainer.setVisibility(View.GONE);
        setStatus("Pick one");
    }

    private LinearLayout.LayoutParams panelParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(3), dp(4), dp(3), dp(4));
        return p;
    }

    private void applyVariant(String original, String variant) {
        hideVariants();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || !original.equals(readTarget(ic))) {
            setStatus("Text changed, tap again");
            return;
        }
        replaceTarget(ic, variant);
        lastOriginal = original;
        lastFixed = variant;
        undoButton.setVisibility(View.VISIBLE);
        setStatus("Replaced");
    }

    private void hideVariants() {
        if (variantsPanel != null) {
            variantsPanel.setVisibility(View.GONE);
            variantsPanel.removeAllViews();
        }
        if (keysContainer != null) {
            keysContainer.setVisibility(View.VISIBLE);
        }
    }

    private void clearUndo() {
        lastOriginal = null;
        lastFixed = null;
        if (undoButton != null) {
            undoButton.setVisibility(View.GONE);
        }
    }

    private void setStatus(String text) {
        if (status != null) {
            status.setText(text);
        }
    }

    private void updateFixButton() {
        if (fixButton != null) {
            fixButton.setAlpha(busy || passwordField ? 0.45f : 1f);
        }
        if (variantsButton != null) {
            variantsButton.setAlpha(busy || passwordField ? 0.45f : 1f);
        }
    }

    private static boolean isPassword(EditorInfo info) {
        if (info == null) {
            return false;
        }
        int cls = info.inputType & InputType.TYPE_MASK_CLASS;
        int variation = info.inputType & InputType.TYPE_MASK_VARIATION;
        if (cls == InputType.TYPE_CLASS_TEXT) {
            return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD;
        }
        return cls == InputType.TYPE_CLASS_NUMBER
                && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
    }
}
