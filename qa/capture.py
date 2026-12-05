#!/usr/bin/env python3
import json, os, re, subprocess, time, xml.etree.ElementTree as ET
from pathlib import Path

pkg = 'io.github.aetherionnox.koreanroman'
ime = pkg + '/.ime.RomanImeService'
out = Path('out/android-previews')
out.mkdir(parents=True, exist_ok=True)

def adb(*args, check=True):
    result=subprocess.run(['adb', *args], capture_output=True, timeout=30)
    if check and result.returncode:
        raise RuntimeError(f'adb {args} exited {result.returncode}: {result.stdout.decode(errors="replace")} {result.stderr.decode(errors="replace")}')
    return result.stdout

def shell(*args, check=True):
    return adb('shell', *args, check=check).decode().strip()

def hierarchy():
    dst='/data/local/tmp/roman-ime-preview.xml'
    shell('rm','-f',dst,check=False)
    last=''
    for options in (['--windows'],[]):
        rr=subprocess.run(['adb','shell','uiautomator','dump',*options,dst],capture_output=True,text=True,timeout=24)
        last=rr.stdout + rr.stderr
        try:
            return list(ET.fromstring(shell('cat',dst)).iter('node'))
        except (ET.ParseError,RuntimeError):
            pass
    raise RuntimeError('Android UI dump failed: '+last)

def desc(n):
    return n.get('content-desc', '')

def txt(n):
    return n.get('text', '')

def center(n):
    x1,y1,x2,y2 = map(int,re.findall(r'\d+',n.get('bounds')))
    return ((x1+x2)//2,(y1+y2)//2)

def find(test, label, seconds=35):
    deadline=time.monotonic()+seconds
    nodes=[]
    while time.monotonic()<deadline:
        try:
            nodes=hierarchy()
            item=next((n for n in nodes if test(n)),None)
            if item is not None:
                return item
        except (ET.ParseError, subprocess.CalledProcessError, RuntimeError, subprocess.TimeoutExpired) as e:
            print(str(e),flush=True)
            time.sleep(.3)
    raise RuntimeError(f'Not found: {label}; suggestions: {[(txt(n),desc(n),n.get("bounds")) for n in nodes][:120]}')

def tap(n):
    shell('input','tap',*map(str,center(n)))

def longpress(n):
    xy=list(map(str,center(n)))
    shell('input','swipe',*xy,*xy,'720')

def screenshot(name):
    time.sleep(.35)
    data=adb('exec-out','screencap','-p')
    assert data.startswith(b'\x89PNG\r\n\x1a\n')
    (out/(name+'.png')).write_bytes(data)

def button(label):
    return find(lambda n:desc(n)==label or txt(n)==label,label)

def type_keys(s):
    nodes = hierarchy()
    keys={desc(n):n for n in nodes if desc(n) in set(s)}
    for c in s:
        tap(keys[c] if c in keys else button(c))

def select(prefix):
    return find(lambda n:desc(n).startswith(prefix),prefix,90)

shell('wm','size','900x1600')
shell('wm','density','360')
shell('settings','put','secure','show_ime_with_hard_keyboard','1')
shell('settings','put','global','window_animation_scale','0')
shell('settings','put','global','transition_animation_scale','0')
shell('settings','put','global','animator_duration_scale','0')
shell('settings','put','global','sysui_demo_allowed','1')
for command, extra in [
    ('enter',[]),('clock',['--es','hhmm','0941']),
    ('battery',['--es','level','100','--es','plugged','false']),
    ('notifications',['--es','visible','false'])
]:
    shell('am','broadcast','-a','com.android.systemui.demo','--es','command',command,*extra,check=False)

start=shell('am','start','-W','-n',pkg+'/.SettingsActivity')
print(start,flush=True)
assert 'Error:' not in start and 'Error type' not in start and 'Status: ok' in start
time.sleep(2)
screenshot('android-app-setup')
(out/'launch-state.txt').write_text(shell('dumpsys','activity','activities',check=False))
user=shell('am','get-current-user')
deadline=time.monotonic()+50
while time.monotonic()<deadline:
    listed=shell('ime','list','-a','-s','--user',user,check=False)
    ime=next((line.strip() for line in listed.splitlines() if line.strip().startswith(pkg+'/')),None)
    if ime:
        break
    time.sleep(1)
if not ime:
    raise RuntimeError('Released IME was not listed for active Android user '+user+': '+listed)
shell('ime','enable','--user',user,ime)
shell('ime','set','--user',user,ime)
assert shell('settings','--user',user,'get','secure','default_input_method')==ime
try:
    editor=find(lambda n:n.get('class')=='android.widget.EditText' and n.get('package')==pkg,'official app test editor',seconds=15)
    tap(editor)
except RuntimeError:
    from PIL import Image
    im=Image.open(out/'android-app-setup.png').convert('RGB')
    tint=(184,199,220)
    strong=[y for y in range(im.height//8,im.height//2) if sum(im.getpixel((x,y)) == tint for x in range(im.width//8,im.width*7//8,3)) > im.width//6]
    groups=[y for i,y in enumerate(strong) if i==0 or y>strong[i-1]+2]
    pair=next(((a,b) for a,b in zip(groups,groups[1:]) if 65 < b-a < 230),None)
    if not pair:
        raise RuntimeError('Could not verify test-editor border in actual rendered screenshot')
    shell('input','tap',str(im.width//2),str((pair[0]+pair[1])//2))
    time.sleep(1)
    screenshot('android-keyboard-open')

# Wait for the actual built-in main dictionary: the preview alone cannot produce
# a multi-syllable dictionary row with this origin, unlike single-Hanja previews.
type_keys('hanguk')
select('한국 · 韓國')
screenshot('Android-optimized-hanguk')
click=select('한국 · 韓國')
tap(click)
find(lambda n:n.get('class')=='android.widget.EditText' and '한국' in txt(n),'Hangul committed')
def clear_editor():
    # Ordinary input event sent through the editor, not directly to the IME.
    shell('input','keyevent','KEYCODE_DEL','KEYCODE_DEL')
observed=[]
def shot_a(name):
    key=button('a')
    sent=time.monotonic()
    tap(key)
    find(lambda n:desc(n).startswith('앱 · app') or desc(n).startswith('안 · 案'),'a with main dictionary',90)
    observed.append({'sequence':name, 'adb_and_uiautomator_upper_bound_ms':round((time.monotonic()-sent)*1000)})
    print('VISIBLE',observed[-1],flush=True)
    (out/'capture-timing.json').write_text(json.dumps(observed,ensure_ascii=False,indent=2))
    screenshot(name)
    expander=button('展开候选')
    tap(expander)
    button('收起候选')
    screenshot(name+'-expanded')
    tap(button('收起候选'))
    shell('input','keyevent','KEYCODE_DEL')
    find(lambda n:n.get('class')=='android.widget.EditText' and n.get('package')==pkg and '아' not in txt(n), 'composition cleared',20)
clear_editor()
shot_a('Android-optimized-a-first-query')
shot_a('Android-optimized-a-repeat')
(out/'device-version.txt').write_text(shell('getprop','ro.build.version.release')+'\n'+shell('dumpsys','package',pkg))
