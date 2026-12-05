import re
import statistics
from pathlib import Path

for name in ("baseline-ime", "candidate-ime"):
    data = (Path("out/panel-tests") / f"{name}-touch.log").read_text()
    rows = [(float(ms), phase) for ms, phase in
            re.findall(r"FIRST_COMPACT_DRAW\|([0-9.Ee+-]+)\|([a-z-]+)", data)]
    assert len(rows) == 18, (name, rows)
    elapsed = [r[0] for r in rows]
    print(f"TOUCH A/B {name}: n={len(rows)} p50={statistics.median(elapsed):.2f}ms "
          f"p90={statistics.quantiles(elapsed,n=10)[-1]:.2f}ms max={max(elapsed):.2f}ms "
          f"before-search-finished={sum(p=='still-searching' for _,p in rows)}")
