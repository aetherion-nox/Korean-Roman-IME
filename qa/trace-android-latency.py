from pathlib import Path
import sys

p = Path(sys.argv[1]) / 'app/src/main/java/io/github/aetherionnox/koreanroman/ime/RomanImeService.java'
s = p.read_text()
s = s.replace('    private long panelGeneration;', '''    private long panelGeneration;
    // Injected only into disposable QA APKs.
    private long perfStart;
    private long perfGen = -1, perfFirstGen = -1;
    private String perfInput = "";
    private void perf(String phase) {
        if (perfGen == generation && !perfInput.isEmpty()) {
            var state = dictionary.state();
            android.util.Log.i("RomanLatency", phase + "|" + generation + "|" + perfInput + "|"
                + ((android.os.SystemClock.elapsedRealtimeNanos() - perfStart) / 1000000.0) + "|"
                + (state.percent() == 100 && !dictionary.isBusy() && !state.basicOnly()));
        }
    }
''')
s = s.replace('''        String spelling = raw.toString();
        boolean jamo =''', '''        String spelling = raw.toString();
        if (Set.of("a", "an", "han", "hanguk", "eu", "de", "jingji", "computer").contains(spelling)) {
            perfGen = generation;
            perfStart = android.os.SystemClock.elapsedRealtimeNanos();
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
assert all(('perf("' + x + '")') in s for x in ('COMPOSE', 'QUERY', 'FIRST_DICTIONARY'))
p.write_text(s)
