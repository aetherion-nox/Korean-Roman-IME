from pathlib import Path
import sys

p = Path(sys.argv[1]) / 'app/src/main/java/io/github/aetherionnox/koreanroman/ime/RomanImeService.java'
s = p.read_text()
s = s.replace('    private long panelGeneration;', '''    private long panelGeneration;
    // Injected only into disposable QA APKs.
    private long perfStart;
    private long perfGen = -1, perfFirstGen = -1;
    private String perfInput = "";
    private String perfLastDictionaryState = "";
    private void perf(String phase) {
        if (perfGen == generation && !perfInput.isEmpty()) {
            var state = dictionary.state();
            String summary = state.count() + "|" + state.phase() + "|" + state.percent()
                + "|" + dictionary.isBusy() + "|" + state.error();
            if (!summary.equals(perfLastDictionaryState)) {
                perfLastDictionaryState = summary;
                android.util.Log.i("RomanLatency", "DICTIONARY|" + summary);
            }
            android.util.Log.i("RomanLatency", phase + "|" + generation + "|" + perfInput + "|"
                + ((android.os.SystemClock.elapsedRealtimeNanos() - perfStart) / 1000000.0) + "|"
                + (state.count() > 0 && state.phase().isEmpty() && state.error().isEmpty() && !dictionary.isBusy() && !state.basicOnly()));
        }
    }
''')
if 'private void refresh(int lookupDelay)' in s:
    s = s.replace('''    private void refresh(int lookupDelay) {
        invalidate();''','''    private void refresh(int lookupDelay) {
        long perfEntry = android.os.SystemClock.elapsedRealtimeNanos();
        invalidate();''',1)
s = s.replace('''    private void refresh() {
        invalidate();''','''    private void refresh() {
        long perfEntry = android.os.SystemClock.elapsedRealtimeNanos();
        invalidate();''',1)
s = s.replace('''        String spelling = raw.toString();
        boolean jamo =''', '''        String spelling = raw.toString();
        if (Set.of("a", "an", "han", "hanguk", "eu", "de", "jingji", "computer").contains(spelling)) {
            perfGen = generation;
            perfStart = perfEntry;
            perfInput = spelling;
        } else perfInput = "";
        boolean jamo =''', 1)
s = s.replace('''if (input != null) input.setComposingText(mechanical.isEmpty() ? spelling : mechanical, 1);
        Request request''','''if (input != null) input.setComposingText(mechanical.isEmpty() ? spelling : mechanical, 1);
        perf("COMPOSE");
        Request request''',1)
s = s.replace('''lookup = () -> search(request, false, found -> applyLookup(request, found));''','''lookup = () -> {
            perf("QUERY");
            search(request, false, found -> applyLookup(request, found));
        };''',1)
s = s.replace('''                item -> badges.getOrDefault(item, 0));
    }''','''                item -> badges.getOrDefault(item, 0));
        if (!hits.isEmpty() && perfFirstGen != generation) {
            perfFirstGen = generation;
            perf("FIRST_DICTIONARY");
        }
    }''',1)
s = s.replace("""        if (applyCompletedLookup(request)) return;""","""        if (applyCompletedLookup(request)) {
            perf("INITIAL_VIEW");
            return;
        }""",1)
s = s.replace("""        display();
        scheduleLookup(request""","""        display();
        perf("INITIAL_VIEW");
        scheduleLookup(request""",1)
assert all(('perf("' + x + '")') in s for x in ('COMPOSE', 'QUERY', 'FIRST_DICTIONARY'))
p.write_text(s)
