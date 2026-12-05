"""Add draw timestamps only to the disposable emulator build."""
from pathlib import Path

file = Path("app/src/main/java/io/github/aetherionnox/koreanroman/ime/KeyboardView.java")
source = file.read_text()
start = "    void setRawInput(String value) {\n        if (!rawInput.equals(value)) {"
probe = """    private long qaTouchReleasedAt;
    private long qaFeedbackStartedAt;
    private boolean qaFeedbackNeeded;
    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (qaFeedbackNeeded && rawInput.equals("a") && candidateBar.isShown()
                && !candidateItems.isEmpty() && candidateItems.get(0).word().equals("아")
                && candidates.isShown() && candidates.getChildCount() > 0
                && candidates.getChildAt(0).isShown() && candidates.getChildAt(0).getWidth() > 0) {
            qaFeedbackNeeded = false;
            android.util.Log.i("CandidateTouchQA", "FIRST_COMPACT_DRAW|" +
                    ((android.os.SystemClock.elapsedRealtimeNanos() - qaFeedbackStartedAt) / 1000000.0)
                    + "|" + (candidateResultsComplete ? "settled" : "still-searching"));
        }
    }

""" + start + """
            qaFeedbackNeeded = value.equals("a") && qaTouchReleasedAt != 0;
            qaFeedbackStartedAt = qaTouchReleasedAt;"""
touch = "    @Override public boolean dispatchTouchEvent(MotionEvent event) {"
assert source.count(start) == source.count(touch) == 1
source = source.replace(start, probe).replace(touch, touch + """
        if (event.getActionMasked() == MotionEvent.ACTION_UP)
            qaTouchReleasedAt = android.os.SystemClock.elapsedRealtimeNanos();""")
file.write_text(source)
