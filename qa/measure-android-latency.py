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
    shell('am','force-stop',pkg)
    shell('am','start','-W','-n',pkg+'/.SettingsActivity')
    user = shell('am','get-current-user')
    for _ in range(45):
        if service in shell('ime','list','-a','-s','--user',user).splitlines(): break
        time.sleep(1)
    else: raise RuntimeError('Test IME did not register')
    shell('ime','enable','--user',user,service)
    shell('ime','set','--user',user,service)
    if shell('settings','get','secure','default_input_method') != service:
        raise RuntimeError('The benchmark IME is not selected after installation')
    focus_editor()

def focus_editor():
    shell('input','tap','365','650')
    time.sleep(1)

def type_word(word):
    key('KEYCODE_ESCAPE')
    key(*('KEYCODE_'+c.upper() for c in word))

# Never accept a ready marker from the previously installed APK.
adb('logcat','-c')
launch()
# Building all spelling and inflection indices from the official release
# dictionary on an emulator takes longer than opening an existing index.
deadline=time.monotonic()+1000
wait_iteration=0
while time.monotonic()<deadline:
    type_word('han')
    time.sleep(.7)
    observed = logs()
    if any(w=='han' and ready=='true' and 'COMPOSE' in s for (_,w,ready),s in observed.items()):break
    if not observed:
        focus_editor()
    wait_iteration += 1
    if wait_iteration % 4 == 1:
        status = [line.strip() for line in adb('logcat','-d','-s','RomanLatency:I','*:S').splitlines()
                  if ' DICTIONARY|' in line or ': DICTIONARY|' in line]
        print(f'Waiting for full index: {status[-1] if status else "IME callback not observed"}',flush=True)
    time.sleep(7)
else:
    raise RuntimeError('Full dictionary or editable field never ready')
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
