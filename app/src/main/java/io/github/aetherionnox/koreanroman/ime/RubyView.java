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

    // Immutable after construction. Share just the geometry, never Views,
    // listeners, pressed states, badges or Android Contexts.
    record Geometry(List<Group> groups, float width) {}
    private final List<Group> groups;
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

    // Scope font measurements to a keyboard instance so a configuration
    // change picks up the new display metrics and fallback fonts.
    static final class StripMetrics {
        final float[] base, reading, roman;
        final int height;
        // Shared for this keyboard configuration. Never mutate these paints after setup.
        final Paint bodyPaint, readingPaint, romanPaint, badgeText, badgeFill;

        StripMetrics(Context context) {
            bodyPaint = paint(context, 20, 0xFF162237);
            readingPaint = paint(context, 10, 0xFF345887);
            romanPaint = paint(context, 9, 0xFF4B617C);
            boolean dark = isDark(context);
            badgeText = labelPaint(context, dark);
            badgeFill = paint(context, 8, dark ? 0xFFBBC9DB : 0xFF526780);
            base = compactExtents(bodyPaint);
            reading = compactExtents(readingPaint);
            roman = compactExtents(romanPaint);
            float total = Ui.dp(context, 4);
            for (float[] e : new float[][]{base, reading, roman}) total += e[1] - e[0];
            height = Math.max(Ui.dp(context, 44), (int) Math.ceil(total));
        }
    }

    private final int tileHeight;

    RubyView(Context context, List<Candidate.RubyGroup> text, boolean compact) {
        this(context, text, compact ? new StripMetrics(context) : null);
    }

    RubyView(Context context, List<Candidate.RubyGroup> text, StripMetrics metrics) {

        this(context, text, metrics, null);
    }

    Geometry geometry() { return new Geometry(groups, contentWidth); }

    RubyView(Context context, List<Candidate.RubyGroup> text, StripMetrics metrics, Geometry cached) {
        super(context);
        compact = metrics != null;
        tileHeight = compact ? metrics.height : rowHeight(context);
        base = compact ? metrics.bodyPaint : paint(context, 22, 0xFF162237);
        reading = compact ? metrics.readingPaint : paint(context, 11, 0xFF345887);
        roman = compact ? metrics.romanPaint : paint(context, 10, 0xFF4B617C);
        compactBase = compact ? metrics.base : null;
        compactReading = compact ? metrics.reading : null;
        compactRoman = compact ? metrics.roman : null;
        columnGap = Ui.dp(context, 3);
        badgeText = compact ? metrics.badgeText : labelPaint(context, isDark(context));
        badgeFill = compact ? metrics.badgeFill : paint(context, 8, isDark(context) ? 0xFFBBC9DB : 0xFF526780);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        if (cached != null) {
            groups = cached.groups();
            contentWidth = cached.width();
            return;
        }
        groups = new ArrayList<>(text.size());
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
    }

    void setSourceBadges(int flags) {
        badges = flags;
        invalidate();
    }

    private static boolean isDark(Context context) {
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private static Paint labelPaint(Context context, boolean dark) {
        Paint p = paint(context, 8, dark ? 0xFF152540 : 0xFFFFFFFF);
        p.setTextSize(Math.min(p.getTextSize(), Ui.dp(context, 9)));
        return p;
    }

    private static Paint paint(Context context, int size, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTextAlign(Paint.Align.CENTER);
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
        if (compact) return new StripMetrics(context).height;
        Paint.FontMetrics base = paint(context, 22, 0).getFontMetrics();
        Paint.FontMetrics small = paint(context, 11, 0).getFontMetrics();
        Paint.FontMetrics lower = paint(context, 10, 0).getFontMetrics();
        return Math.max(Ui.dp(context, 68), (int) Math.ceil(base.bottom - base.top
                + small.bottom - small.top + lower.bottom - lower.top + Ui.dp(context, 13)));
    }

    int naturalWidth() {
        return (int) Math.ceil(Ui.dp(getContext(), 24) + contentWidth);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(resolveSize(naturalWidth(), widthSpec), resolveSize(tileHeight, heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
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
            Paint.FontMetrics body = base.getFontMetrics();
            Paint.FontMetrics small = reading.getFontMetrics();
            Paint.FontMetrics lower = roman.getFontMetrics();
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
        canvas.drawText(text, center, baseline, paint);
    }
}
