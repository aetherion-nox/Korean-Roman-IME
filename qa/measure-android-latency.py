import json
import re
import statistics
import subprocess
import sys
import time
from pathlib import Path

pkg = 'io.github.aetherionnox.koreanroman'
service = pkg + '/.ime.RomanImeService'
cases = ('a','eu','de','hanguk','jingji','computer')

def adb(*args, limit=40):
    return subprocess.check_output(['adb',*args],timeout=limit).decode('utf-8','replace').strip()
def shell(*args, limit=40):
    return adb('shell',*args,limit=limit)
def key(*names):
    return shell('input','keyevent',*names)
def logs():
    text = adb('logcat','-d','-s','RomanLatency:I','*:S')
    samples = {}
    for phase, seq, word, ms, ready in re.findall(r'(COMPOSE|INITIAL_VIEW|QUERY|FIRST_DICTIONARY)\|(\d+)\|([a-z]+)\|([0-9.Ee+\-]+)\|(true|false)',text):
        samples.setdefault((int(seq),word,ready),{})[phase] = float(ms)
    return samples

def launch():
    shell('wm','size','900x1600')
    shell('wm','density','360')
    shell('settings','put','secure','show_ime_with_hard_keyboard','1')
    shell('settings','put','global','window_animation_scale','0')
    shell('settings','put','global','transition_animation_scale','0')
    shell('settings','put','global','animator_duration_scale','0')
    user = shell('am','get-current-user')
    for _ in range(45):
        if service in shell('ime','list','-a','-s','--user',user).splitlines(): break
        time.sleep(1)
    else: raise RuntimeError('Test IME did not register')
    shell('ime','enable','--user',user,service)
    shell('ime','set','--user',user,service)
    if shell('settings','get','secure','default_input_method') != service:
        raise RuntimeError('The benchmark IME is not selected after installation')
    result = shell('am','start','-W','-n',pkg+'/.PerfEditorActivity')
    if 'Error:' in result:
        raise RuntimeError(result)
    focus_editor()

def focus_editor():
    shell('input','tap','320','120')
    time.sleep(1)

def type_word(word):
    key('KEYCODE_ESCAPE')
    key(*('KEYCODE_'+c.upper() for c in word))

# Never accept a ready marker from the previously installed APK.
adb('logcat','-c')
launch()
# Wait for the index without hammering the IME while it is building.
deadline=time.monotonic()+650
while time.monotonic()<deadline:
    editor_state=[line.strip() for line in adb('logcat','-d','-s','RomanLatency:I','*:S').splitlines()
                  if ': EDITOR|' in line]
    if editor_state and 'EDITOR|READY|' in editor_state[-1]:
        print(editor_state[-1], flush=True)
        break
    print(editor_state[-1] if editor_state else 'Waiting for editor', flush=True)
    time.sleep(12)
else:
    raise RuntimeError('The official dictionary index did not become ready')
for _ in range(5):
    focus_editor()
    type_word('han')
    time.sleep(.5)
    if any(w=='han' and ready=='true' and 'COMPOSE' in s for (_,w,ready),s in logs().items()):
        break
else:
    raise RuntimeError('The focused editor did not deliver an IME key event')
adb('logcat','-c')
for _ in range(4):
    for word in cases:
        type_word(word)
        time.sleep(.3)
key('KEYCODE_ESCAPE')
samples = logs()
out={}
for word in cases:
    matched=[s for (_,w,ready),s in samples.items() if w==word and ready=='true']
    if sum('COMPOSE' in sample and 'FIRST_DICTIONARY' in sample for sample in matched)<3:
        state = [(w, ready, list(phases)) for (_,w,ready),phases in samples.items()]
        print(f'Observed phases: {state}', flush=True)
        print(shell('dumpsys','input_method')[-7000:], flush=True)
        raise RuntimeError(f'Missing real keyboard samples for {word}: {matched}')
    out[word]={'samples':matched}
    for phase in ('COMPOSE','INITIAL_VIEW','QUERY','FIRST_DICTIONARY'):
        times=[s[phase] for s in matched if phase in s]
        out[word][phase]={'n':len(times),'median_ms':round(statistics.median(times),3) if times else None}
    print(word,out[word],flush=True)
Path(sys.argv[1]).write_text(json.dumps(out,indent=2))
