package com.greener.aurora;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Aurora's Search box. Fire OS gives other apps no speech recognition, but its own keyboard can
 * dictate: with this box selected, hold the remote's mic button and speak, and Fire TV types the
 * words in. Typing with Fire TV's keyboard works too. The words go back to Aurora's Home, which
 * shows a row of places to search.
 */
public class SearchActivity extends Activity {
    private EditText box;
    private boolean forKey;                       // asking for a Gemini key rather than something to search for

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        forKey = getIntent().getBooleanExtra("key", false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
        float dp = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF111215);
        root.setPadding((int) (96 * dp / 2 * 2), (int) (60 * dp), (int) (96 * dp), 0);

        TextView title = new TextView(this);
        title.setText("Search or ask Genie");
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 34);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Hold the mic button on your remote and speak: a title, an actor, or something like \u201ca funny film for tonight\u201d. Or type it, then press Search.");
        hint.setTextColor(0xFFB4B6BD);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        hint.setPadding(0, (int) (10 * dp), 0, (int) (22 * dp));
        root.addView(hint);

        box = new EditText(this);
        box.setSingleLine(true);
        box.setTextColor(Color.WHITE);
        box.setHintTextColor(0xFF8A8C93);
        box.setHint("Films, shows, people\u2026");
        box.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 28);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        box.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        box.setPadding((int) (20 * dp), (int) (14 * dp), (int) (20 * dp), (int) (14 * dp));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF24272F);
        bg.setCornerRadius(14 * dp);
        bg.setStroke((int) (2 * dp), 0xFF8FE3A0);
        box.setBackground(bg);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int action, KeyEvent e) {
                if (action == EditorInfo.IME_ACTION_SEARCH || action == EditorInfo.IME_ACTION_DONE || action == EditorInfo.IME_ACTION_GO
                        || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER && e.getAction() == KeyEvent.ACTION_DOWN)) {
                    send();
                    return true;
                }
                return false;
            }
        });
        root.addView(box, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        if (forKey) {
            title.setText("Genie key");
            hint.setText("Make a free key at aistudio.google.com/apikey on your phone. Type it here, or paste it with the keyboard in the Fire TV phone app.");
            box.setHint("Your Gemini key");
            box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
            box.setImeOptions(EditorInfo.IME_ACTION_DONE);
        }
        setContentView(root);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        box.requestFocus();
        box.postDelayed(new Runnable() { @Override public void run() {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(box, InputMethodManager.SHOW_IMPLICIT);
        } }, 250);
    }

    private void send() {
        String q = box.getText().toString().trim();
        if (q.isEmpty()) return;
        startActivity(new Intent(this, MainActivity.class).putExtra(forKey ? "genieKey" : "search", q)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    @Override
    public void onBackPressed() {
        super.onBackPressed();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }
}
