from pathlib import Path
import json,statistics

a,b=[json.loads(Path(f'out/latency/{mode}.json').read_text()) for mode in ('before','after')]
assert a.keys()==b.keys()
for word in a:
    paired=[x[word]['samples'] for x in (a,b)]
    assert all(len(samples)==4 for samples in paired)
    assert len({sample['fingerprint'] for arm in paired for sample in arm})==1, word
    print(f"RANK {word}: final order unchanged in all 8 cold lookups")
    def median(phase):
        return tuple(round(statistics.median(values),2) if values else None
                     for arm in paired if (values:=[s[phase] for s in arm if phase in s]) is not None)
    print(f"ROMAN READINESS {word}: first {median('FIRST_ROMAN')}, full {median('SETTLED')}")
for phase in ('COMPOSE','QUERY','NORMAL','SETTLED','FIRST_ROMAN'):
    both=[[s[phase] for row in variant.values() for s in row['samples'] if phase in s] for variant in (a,b)]
    print(f"ROMAN POOLED {phase}: {[round(statistics.median(values),2) if values else None for values in both]} ms, n={[len(v) for v in both]}")
