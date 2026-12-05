from pathlib import Path
import json
import statistics

a,b = [json.loads(Path(f'out/latency/{name}.json').read_text()) for name in ('before','after')]
assert a.keys() == b.keys()
for word in a:
    fingerprints={x['fingerprint'] for revision in (a,b) for x in revision[word]['samples']}
    assert len(fingerprints)==1, (word, fingerprints)
    print(f"RANK {word}: equal final order for cold and cached searches")
for phase in ('COMPOSE','QUERY','NORMAL','SETTLED'):
    both=[[row['samples'][0][phase] for row in revision.values()] for revision in (a,b)]
    print(f"RANK TIMING {phase}: {statistics.median(both[0]):.2f}ms -> {statistics.median(both[1]):.2f}ms median across {len(both[0])} cold spellings")
for word in a:
    before=a[word]['samples'][0]['SETTLED']; after=b[word]['samples'][0]['SETTLED']
    print(f"RANK FULL {word}: {before:.2f}ms -> {after:.2f}ms")

for word in a:
    before=a[word]['samples'][0].get('FIRST_ROMAN'); after=b[word]['samples'][0].get('FIRST_ROMAN')
    print(f"FIRST ROMAN {word}: {before}ms -> {after}ms (None means no Roman-origin match)")
