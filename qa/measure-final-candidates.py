import json
import re
import statistics
import subprocess
import sys
import time
from pathlib import Path

pkg = 'io.github.aetherionnox.koreanroman'
service = pkg + '/.ime.RomanImeService'
cases = ('a','eu','de','han','hak','na','hanguk','computer')

def adb(*args, limit=40):
    return subprocess.check_output(['adb',*args],timeout=limit).decode('utf-8','replace').strip()
def shell(*args, limit=40):
    return adb('shell',*args,limit=limit)
def key(*names):
    return shell('input','keyevent',*names)
def logs():
    text = adb('logcat','-d','-s','RomanLatency:I','*:S')
    samples = {}
    for phase, seq, word, ms, ready, fingerprint in re.findall(
            r'(COMPOSE|QUERY|NORMAL|SETTLED|CACHE|FIRST_ROMAN|FIRST_DICTIONARY)\|(\d+)\|([a-z]+)\|([0-9.Ee+\-]+)\|(true|false)\|([a-f0-9]+)', text):
        sample = samples.setdefault((int(seq),word,ready),{})
        sample[phase] = float(ms)
        if phase in ('SETTLED','CACHE'):
            sample['fingerprint'] = fingerprint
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
results={mode:{word:[] for word in cases} for mode in ('before','after')}
mode_trial=0
for trial in range(4):
    for i,word in enumerate(cases):
        for enabled in ((False,True) if (trial+i)%2==0 else (True,False)):
            mode='after' if enabled else 'before'
            expect=str(enabled).lower()
            mode_trial+=1
            switch=shell('am','start','-W','-n',pkg+'/.PerfEditorActivity',
                         '--activity-single-top','--ez','combineBatches',expect,'--ei','modeTrial',str(mode_trial))
            if 'Error:' in switch:
                raise RuntimeError(switch)
            expected=f'MODE|{expect}|{mode_trial}'
            wait_mode=time.monotonic()+5
            while time.monotonic()<wait_mode:
                modes=[line for line in adb('logcat','-d','-s','RomanLatency:I','*:S').splitlines()
                       if ': MODE|' in line]
                if modes and modes[-1].endswith(expected): break
                time.sleep(.07)
            else:
                raise RuntimeError('Benchmark flag did not switch: '+str(modes[-3:]))
            previous=max((seq for seq,_,_ in logs().keys()), default=-1)
            type_word(word)
            deadline=time.monotonic()+8
            while time.monotonic()<deadline:
                ordered=[(seq,row) for (seq,w,ready),row in logs().items()
                         if seq>previous and w==word and ready=='true']
                if ordered and 'SETTLED' in max(ordered,key=lambda t:t[0])[1]:
                    results[mode][word].append(max(ordered,key=lambda t:t[0])[1])
                    break
                time.sleep(.06)
            else:
                raise RuntimeError(f'No completed ranked candidates for {mode} {word}: '+str(ordered))
key('KEYCODE_ESCAPE')
for mode,data in results.items():
    report={word:{'samples':rows} for word,rows in data.items()}
    Path(sys.argv[1], mode+'.json').write_text(json.dumps(report,indent=2))
