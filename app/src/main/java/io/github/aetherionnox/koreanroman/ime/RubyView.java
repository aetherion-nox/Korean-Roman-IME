package io.github.aetherionnox.koreanroman.ime;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import io.github.aetherionnox.koreanroman.core.Candidate;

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

    RubyView(Context context, List<Candidate.RubyGroup> text) {
        super(context);
        base = paint(context, 22, 0xFF162237);
        reading = paint(context, 11, 0xFF345887);
        roman = paint(context, 10, 0xFF4B617C);
        columnGap = Ui.dp(context, 3);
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

    private static Paint paint(Context context, int size, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                size, context.getResources().getDisplayMetrics()));
        p.setColor(color);
        return p;
    }

    static int rowHeight(Context context) {
        Paint.FontMetrics base = paint(context, 22, 0).getFontMetrics();
        Paint.FontMetrics small = paint(context, 11, 0).getFontMetrics();
        Paint.FontMetrics lower = paint(context, 10, 0).getFontMetrics();
        return Math.max(Ui.dp(context, 68), (int) Math.ceil(base.bottom - base.top
                + small.bottom - small.top + lower.bottom - lower.top + Ui.dp(context, 13)));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        float width = Ui.dp(getContext(), 24) + contentWidth;
        setMeasuredDimension(resolveSize((int) Math.ceil(width), widthSpec),
                resolveSize(rowHeight(getContext()), heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Paint.FontMetrics body = base.getFontMetrics();
        Paint.FontMetrics small = reading.getFontMetrics();
        Paint.FontMetrics lower = roman.getFontMetrics();
        float lowerBaseline = getHeight() - Ui.dp(getContext(), 5) - lower.bottom;
        float baseline = lowerBaseline + lower.top - body.bottom - Ui.dp(getContext(), 2);
        float upperBaseline = baseline + body.top - small.bottom - Ui.dp(getContext(), 2);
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
    }

    private static void drawCentered(Canvas canvas, String text, float center, float baseline, Paint paint) {
        canvas.drawText(text, center - paint.measureText(text) / 2, baseline, paint);
    }
}
