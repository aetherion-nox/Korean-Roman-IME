"""Transparently time known synthetic inputs in the CI-only build."""
from pathlib import Path
import sys

p = Path(sys.argv[1]) / 'app/src/main/java/io/github/aetherionnox/koreanroman/ime/RomanImeService.java'
s = p.read_text()
def inject(anchor, change):
    global s
    assert s.count(anchor) == 1, anchor
    s = s.replace(anchor, change, 1)

anchor = '    private long panelGeneration;'
inject(anchor, anchor+'''
    public static volatile boolean perfCombine;
    private static volatile boolean perfDisableCompletedCache = true;
    private long perfStart, perfGeneration = -1, perfNormalGeneration = -1, perfRomanGeneration = -1, perfDictionaryGeneration = -1;
    private String perfInput = "";
    private void perfCandidate(String stage, boolean fingerprint) {
        if (perfGeneration != generation) return;
        var state = dictionary.state();
        boolean ready = state.count() > 0 && state.phase().isEmpty() && !state.basicOnly()
                && !dictionary.isBusy() && state.error().isEmpty();
        double millis = (android.os.SystemClock.elapsedRealtimeNanos() - perfStart) / 1000000.0;
        // Fingerprint the ordered Hit objects (including badges and evidence);
        // computing it is outside the measured interval.
        String key = fingerprint ? Integer.toHexString(hits.toString().hashCode()) : "0";
        android.util.Log.i("RomanLatency", stage + "|" + generation + "|" + perfInput + "|"
                + millis + "|" + ready + "|" + key);
    }''')
inject('''    private void refresh(int lookupDelay) {
        invalidate();
        String spelling = raw.toString();''','''    private void refresh(int lookupDelay) {
        long tapNanos = android.os.SystemClock.elapsedRealtimeNanos();
        invalidate();
        String spelling = raw.toString();
        if (Set.of("a","han","eu","de","hak","na","hanguk","computer").contains(spelling)) {
            perfStart = tapNanos;
            perfInput = spelling;
            perfGeneration = generation;
        }''')
inject('''        if (input != null) input.setComposingText(mechanical.isEmpty() ? spelling : mechanical, 1);
        Request request''','''        if (input != null) input.setComposingText(mechanical.isEmpty() ? spelling : mechanical, 1);
        perfCandidate("COMPOSE", false);
        Request request''')
inject('''        applyLookup(request, cached);
        return true;''','''        applyLookup(request, cached);
        perfCandidate("CACHE", true);
        return true;''')
inject('''        lookup = () -> search(request, false, found -> applyLookup(request, found));''',
       '''        lookup = () -> {
            perfCandidate("QUERY", false);
            search(request, false, found -> applyLookup(request, found));
        };''')
inject('''        hitRevision = request.revision;
        display();
    }''','''        hitRevision = request.revision;
        display();
        if (!candidateLookupPending) perfCandidate("SETTLED", true);
        else if (perfNormalGeneration != generation) {
            perfNormalGeneration = generation;
            perfCandidate("NORMAL", false);
        }
    }''')
inject('''    private void display() {
        if (keyboard == null) return;''','''    private void display() {
        if (keyboard == null) return;
        if (perfGeneration == generation && perfDictionaryGeneration != generation && !hits.isEmpty()) {
            perfDictionaryGeneration = generation;
            perfCandidate("FIRST_DICTIONARY", false);
        }
        if (perfGeneration == generation && perfRomanGeneration != generation && hits.stream()
                .anyMatch(hit -> hit.channels().stream().anyMatch(channel ->
                    channel.channel().equals("RR2000") || channel.channel().equals("MOE1959")))) {
            perfRomanGeneration = generation;
            perfCandidate("FIRST_ROMAN", false);
        }''')
inject('''                    if (!deferNormal && !normal.isEmpty() && !finalReady.get()) {''',
       '''                    if (!perfCombine) {
                        if (!normal.isEmpty()) apply.accept(normal);
                    } else if (!deferNormal && !normal.isEmpty() && !finalReady.get()) {''')
inject("private boolean applyCompletedLookup(Request request) {",
       "private boolean applyCompletedLookup(Request request) {\n        if (perfDisableCompletedCache) return false;")
p.write_text(s)
