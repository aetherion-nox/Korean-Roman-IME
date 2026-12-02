package io.github.aetherionnox.koreanroman.ime;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import java.util.ArrayList;
import java.util.List;

@android.annotation.SuppressLint("ViewConstructor")
final class RubyView extends View {
    private record Column(Candidate.RubyCell text, float width) {}
    private record Group(String reading, List<Column> columns, float columnsWidth, float width) {}

    private final List<Group> groups = new ArrayList<>();
    private final Paint base;
    private final Paint reading;
    private final Paint roman;
    private final int columnGap;
    private final float contentWidth;
    private final Paint badgeText;
    private final Paint badgeFill;
    private int badges;
    private final boolean compact;
    private final float[] compactBase, compactReading, compactRoman;

    RubyView(Context context, List<Candidate.RubyGroup> text) {
        this(context, text, false);
    }

    RubyView(Context context, List<Candidate.RubyGroup> text, boolean compact) {
        super(context);
        this.compact = compact;
        base = paint(context, compact ? 20 : 22, 0xFF162237);
        reading = paint(context, compact ? 10 : 11, 0xFF345887);
        roman = paint(context, compact ? 9 : 10, 0xFF4B617C);
        compactBase = compact ? compactExtents(base) : null;
        compactReading = compact ? compactExtents(reading) : null;
        compactRoman = compact ? compactExtents(roman) : null;
        columnGap = Ui.dp(context, 3);
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        badgeText = paint(context, 8, dark ? 0xFF152540 : 0xFFFFFFFF);
        badgeText.setTextSize(Math.min(badgeText.getTextSize(), Ui.dp(context, 9)));
        badgeFill = paint(context, 8, dark ? 0xFFBBC9DB : 0xFF526780);
        float width = 0;
        for (Candidate.RubyGroup part : text) {
            List<Column> columns = new ArrayList<>();
            float columnsWidth = 0;
            for (Candidate.RubyCell cell : part.cells()) {
                float cellWidth = Math.max(base.measureText(cell.base()), roman.measureText(cell.romanization()));
                if (!columns.isEmpty()) columnsWidth += columnGap;
                columns.add(new Column(cell, cellWidth));
                columnsWidth += cellWidth;
            }
            float groupWidth = Math.max(columnsWidth, reading.measureText(part.reading()));
            if (!groups.isEmpty()) width += columnGap;
            groups.add(new Group(part.reading(), columns, columnsWidth, groupWidth));
            width += groupWidth;
        }
        contentWidth = width;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    void setSourceBadges(int flags) {
        badges = flags;
        invalidate();
    }

    private static Paint paint(Context context, int size, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                size, context.getResources().getDisplayMetrics()));
        p.setColor(color);
        return p;
    }

    static int rowHeight(Context context) {
        return rowHeight(context, false);
    }

    // Use normal line metrics plus measured fallback glyphs, rather than the font's
    // extreme global top/bottom bounds, in the compact strip only.
    private static float[] compactExtents(Paint p) {
        Paint.FontMetrics fm = p.getFontMetrics();
        android.graphics.Rect bounds = new android.graphics.Rect();
        String sample = "한글힣ㄱㅏ漢字國龜あアAgjpQyÉÅŏŭç0123";
        p.getTextBounds(sample, 0, sample.length(), bounds);
        return new float[] {Math.min(fm.ascent, bounds.top), Math.max(fm.descent, bounds.bottom)};
    }

    static int rowHeight(Context context, boolean compact) {
        if (compact) {
            float total = Ui.dp(context, 4);
            for (int size : new int[]{20, 10, 9}) {
                float[] extents = compactExtents(paint(context, size, 0));
                total += extents[1] - extents[0];
            }
            return Math.max(Ui.dp(context, 44), (int) Math.ceil(total));
        }
        Paint.FontMetrics base = paint(context, 22, 0).getFontMetrics();
        Paint.FontMetrics small = paint(context, 11, 0).getFontMetrics();
        Paint.FontMetrics lower = paint(context, 10, 0).getFontMetrics();
        return Math.max(Ui.dp(context, 68), (int) Math.ceil(base.bottom - base.top
                + small.bottom - small.top + lower.bottom - lower.top + Ui.dp(context, 13)));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        float width = Ui.dp(getContext(), 24) + contentWidth;
        setMeasuredDimension(resolveSize((int) Math.ceil(width), widthSpec),
                resolveSize(rowHeight(getContext(), compact), heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Paint.FontMetrics body = base.getFontMetrics();
        Paint.FontMetrics small = reading.getFontMetrics();
        Paint.FontMetrics lower = roman.getFontMetrics();
        float lowerBaseline, baseline, upperBaseline;
        if (compact) {
            float gap = Ui.dp(getContext(), 1);
            float block = compactBase[1] - compactBase[0] + compactReading[1] - compactReading[0]
                    + compactRoman[1] - compactRoman[0] + 2 * gap;
            float bottom = Math.max(gap, (getHeight() - block) / 2f);
            lowerBaseline = getHeight() - bottom - compactRoman[1];
            baseline = lowerBaseline + compactRoman[0] - compactBase[1] - gap;
            upperBaseline = baseline + compactBase[0] - compactReading[1] - gap;
        } else {
            lowerBaseline = getHeight() - Ui.dp(getContext(), 5) - lower.bottom;
            baseline = lowerBaseline + lower.top - body.bottom - Ui.dp(getContext(), 2);
            upperBaseline = baseline + body.top - small.bottom - Ui.dp(getContext(), 2);
        }
        float x = (getWidth() - contentWidth) / 2;
        for (Group group : groups) {
            drawCentered(canvas, group.reading, x + group.width / 2, upperBaseline, reading);
            float cellX = x + (group.width - group.columnsWidth) / 2;
            for (Column column : group.columns) {
                float center = cellX + column.width / 2;
                drawCentered(canvas, column.text.base(), center, baseline, base);
                drawCentered(canvas, column.text.romanization(), center, lowerBaseline, roman);
                cellX += column.width + columnGap;
            }
            x += group.width + columnGap;
        }
        float radius = Ui.dp(getContext(), 6);
        float centerX = getWidth() - radius;
        float centerY = radius + Ui.dp(getContext(), 2);
        if ((badges & DictionaryStore.PINYIN_BADGE) != 0) {
            drawBadge(canvas, "拼", centerX, centerY, radius);
            centerY += radius * 2 + Ui.dp(getContext(), 1);
        }
        if ((badges & DictionaryStore.LOAN_BADGE) != 0) {
            drawBadge(canvas, "外", centerX, centerY, radius);
            centerY += radius * 2 + Ui.dp(getContext(), 1);
        }
        if ((badges & DictionaryStore.JAPANESE_BADGE) != 0)
            drawBadge(canvas, "日", centerX, centerY, radius);
    }

    private void drawBadge(Canvas canvas, String label, float x, float y, float radius) {
        canvas.drawCircle(x, y, radius, badgeFill);
        drawCentered(canvas, label, x, y - (badgeText.ascent() + badgeText.descent()) / 2, badgeText);
    }

    private static void drawCentered(Canvas canvas, String text, float center, float baseline, Paint paint) {
        canvas.drawText(text, center - paint.measureText(text) / 2, baseline, paint);
    }
}
