package io.github.aetherionnox.koreanroman.ime;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.widget.TextView;

final class Ui {
    private Ui() {}

    static int dp(Context context, float size) { return Math.round(context.getResources().getDisplayMetrics().density * size); }

    static RippleDrawable tile(Context context, int color, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radius));
        return new RippleDrawable(ColorStateList.valueOf(0x293561A1), shape, null);
    }

    static TextView label(Context context, String text, float size) {
        TextView label = new TextView(context);
        label.setText(io.github.aetherionnox.koreanroman.UiLanguage.text(context, text));
        label.setTextSize(size);
        label.setTextColor(0xFF152540);
        label.setGravity(Gravity.CENTER);
        return label;
    }

    static final int WHITE = Color.WHITE;
    static final int LIGHT = 0xFFEAF0FA;
    static final int ACTIVE = 0xFFD0E1FC;
    static final int MUTED = 0xFFDFE7F3;
}
