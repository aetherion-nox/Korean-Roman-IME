"""Add timing hooks only in disposable QA checkouts. No input text is logged."""
from pathlib import Path
import sys

root = Path(sys.argv[1]) / "app/src"
service = next((root / "main").rglob("RomanImeService.java"))
test = next((root / "androidTest").rglob("KeyboardOnDeviceTest.java"))
source = service.read_text()
source = source.replace("    private void refresh(int lookupDelay) {", """
    private long qaStart;
    private int qaInput;
    private boolean qaFirst, qaComplete;
    private void refresh(int lookupDelay) {
        qaStart = System.nanoTime();
        qaInput++;
        qaFirst = qaComplete = false;""")
source = source.replace("item -> badges.getOrDefault(item, 0), !candidateLookupPending);", """
                item -> badges.getOrDefault(item, 0), !candidateLookupPending);
        if (raw.length() > 0 && !hits.isEmpty() && !qaComplete) {
            int ticket = qaInput;
            keyboard.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                public boolean onPreDraw() {
                    keyboard.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (ticket != qaInput || raw.length() == 0 || hits.isEmpty()) return true;
                    long us = (System.nanoTime() - qaStart) / 1000;
                    if (!qaFirst) android.util.Log.i("ImeLatency", "first " + ticket + " " + us);
                    qaFirst = true;
                    if (!candidateLookupPending && !qaComplete) {
                        qaComplete = true;
                        android.util.Log.i("ImeLatency", "complete " + ticket + " " + us);
                    }
                    return true;
                }
            });
            keyboard.invalidate();
        }""")
assert "ImeLatency" in source
service.write_text(source)
s = test.read_text()
start = s.index('        Prefs prefs = new Prefs(context);', s.index("void actualImeCanSelectFromTheCompletedExpandedPanel"))
end = s.index('        keys("jingji");', start)
s = s[:s.rindex("}")] + """
    @Test public void lookupLatency() throws Exception {
        Fixtures.await("load release dictionary", 1500000, () -> !store.isBusy());
        assertEquals("", store.state().error());
        assertEquals(store.state().error(), 56555, store.state().count());
        android.os.SystemClock.sleep(12000);
""" + s[start:end] + """
        for (String input : new String[]{"a","b","h","s","g","n","y","w","d","i","k","j","m","t",
                                          "ha","de","da","ga","hanguk","jingji","hada","hua","coffee"}) {
            keys(input);
            android.os.SystemClock.sleep(450);
            for (int i = 0; i < input.length(); i++) tap(By.desc("退格"));
            expect("");
        }
    }
}
"""
test.write_text(s)
