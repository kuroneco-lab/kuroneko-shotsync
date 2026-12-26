package jp.kuroneko.shotsync;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Large black-and-white UI helpers for the BOOX e-ink screen. */
public class Ui {
    public static final int GRAY_TEXT = Color.rgb(0x55, 0x55, 0x55);
    public static final int GRAY_BG = Color.rgb(0xEE, 0xEE, 0xEE);

    public static TextView label(Context c, String text, float sp, boolean bold) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(Color.BLACK);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, 18, 0, 6);
        return t;
    }

    /** Secondary button: white background, thick black border, black text. */
    public static Button bigButton(Context c, String text, View.OnClickListener onClick) {
        Button b = baseButton(c, text, onClick);
        b.setTextColor(Color.BLACK);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setStroke(4, Color.BLACK);
        bg.setCornerRadius(10);
        b.setBackground(bg);
        return b;
    }

    /** Primary button: black filled, white bold text. */
    public static Button primaryButton(Context c, String text, View.OnClickListener onClick) {
        Button b = baseButton(c, text, onClick);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.BLACK);
        bg.setStroke(4, Color.BLACK);
        bg.setCornerRadius(10);
        b.setBackground(bg);
        return b;
    }

    /** Small white box button (wrap-content width), e.g. 戻る / 保存. */
    public static Button smallButton(Context c, String text, View.OnClickListener onClick) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(19);
        b.setAllCaps(false);
        b.setTextColor(Color.BLACK);
        b.setPadding(30, 14, 30, 14);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setStroke(4, Color.BLACK);
        bg.setCornerRadius(8);
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 8, 0, 8);
        b.setLayoutParams(lp);
        if (onClick != null) b.setOnClickListener(onClick);
        return b;
    }

    private static Button baseButton(Context c, String text, View.OnClickListener onClick) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(22);
        b.setAllCaps(false);
        b.setPadding(16, 22, 16, 22);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 8, 0, 8);
        b.setLayoutParams(lp);
        if (onClick != null) b.setOnClickListener(onClick);
        return b;
    }

    public static CheckBox bigCheck(Context c, String text, boolean checked, View.OnClickListener onClick) {
        CheckBox cb = new CheckBox(c);
        cb.setText(text);
        cb.setTextSize(22);
        cb.setTextColor(Color.BLACK);
        cb.setChecked(checked);
        cb.setPadding(0, 14, 0, 14);
        if (onClick != null) cb.setOnClickListener(onClick);
        return cb;
    }

    public static EditText bigEdit(Context c, String hint, String value) {
        EditText e = new EditText(c);
        e.setHint(hint);
        if (value != null) e.setText(value);
        e.setTextSize(20);
        e.setTextColor(Color.BLACK);
        e.setHintTextColor(Color.DKGRAY);
        e.setSingleLine(false);
        e.setPadding(16, 16, 16, 16);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setStroke(3, Color.BLACK);
        bg.setCornerRadius(8);
        e.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 8, 0, 8);
        e.setLayoutParams(lp);
        return e;
    }

    // ---------- v0.3 design parts (black / white / gray only) ----------

    /** Black header band with a white icon, white bold title and a small white subtitle. */
    public static LinearLayout headerBand(Context c, String title, String subtitle) {
        LinearLayout band = new LinearLayout(c);
        band.setOrientation(LinearLayout.HORIZONTAL);
        band.setBackgroundColor(Color.BLACK);
        band.setPadding(28, 26, 28, 26);
        band.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        band.setLayoutParams(blp);

        ImageView icon = new ImageView(c);
        icon.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(72, 72);
        ilp.setMargins(0, 0, 24, 0);
        icon.setLayoutParams(ilp);
        band.addView(icon);

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(30);
        t.setTextColor(Color.WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = new TextView(c);
            s.setText(subtitle);
            s.setTextSize(15);
            s.setTextColor(Color.WHITE);
            s.setPadding(2, 6, 0, 0);
            texts.addView(s);
        }
        band.addView(texts);
        return band;
    }

    /** Black section title bar with white bold text. */
    public static TextView sectionBar(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(21);
        t.setTextColor(Color.WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setBackgroundColor(Color.BLACK);
        t.setPadding(20, 14, 20, 14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 26, 0, 0);
        t.setLayoutParams(lp);
        return t;
    }

    /** Bordered white card (vertical LinearLayout) to group related rows. */
    public static LinearLayout card(Context c) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(22, 16, 22, 16);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setStroke(3, Color.BLACK);
        bg.setCornerRadius(8);
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 10, 0, 14);
        card.setLayoutParams(lp);
        return card;
    }

    /** Small gray help caption shown under a section bar. */
    public static TextView caption(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(15);
        t.setTextColor(GRAY_TEXT);
        t.setPadding(4, 10, 4, 2);
        return t;
    }

    /** One labelled row inside a card: bold label (left) + value (right of it). Returns the value view. */
    public static TextView addRow(Context c, LinearLayout card, String labelText) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, 8, 0, 8);
        TextView lab = new TextView(c);
        lab.setText(labelText);
        lab.setTextSize(18);
        lab.setTextColor(Color.BLACK);
        lab.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.setMargins(0, 0, 16, 0);
        lab.setLayoutParams(llp);
        row.addView(lab);
        TextView val = new TextView(c);
        val.setTextSize(18);
        val.setTextColor(Color.BLACK);
        val.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(val);
        card.addView(row);
        return val;
    }

    /** Thin gray divider line for use inside cards. */
    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(Color.rgb(0xBB, 0xBB, 0xBB));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 2);
        lp.setMargins(0, 6, 0, 6);
        v.setLayoutParams(lp);
        return v;
    }

    /** Bold title line used at the top of a destination card. */
    public static TextView cardTitle(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(22);
        t.setTextColor(Color.BLACK);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, 4, 0, 4);
        return t;
    }

    /** Plain value/status line (18sp). */
    public static TextView line(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(18);
        t.setTextColor(Color.BLACK);
        t.setPadding(0, 4, 0, 4);
        return t;
    }

    /** Bordered text area that shows a connection-test result under the test button. */
    public static TextView resultArea(Context c, String placeholder) {
        TextView t = new TextView(c);
        t.setText(placeholder);
        t.setTextSize(17);
        t.setTextColor(GRAY_TEXT);
        t.setPadding(16, 14, 16, 14);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setStroke(3, Color.BLACK);
        bg.setCornerRadius(8);
        t.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 8, 0, 8);
        t.setLayoutParams(lp);
        return t;
    }

    /** Centered gray footer line. */
    public static TextView footer(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(14);
        t.setTextColor(GRAY_TEXT);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 22, 0, 10);
        return t;
    }
}
