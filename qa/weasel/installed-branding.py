"""Verify icon frames and native context menus from installed Windows PE files.

Runs in Windows installer QA. No COM server is loaded; x86 resources can be
checked from the same process as x64. A shell-owned context menu isn't our menu.
"""
import struct as s
import sys
from pathlib import Path
def t(data, offset, layout):
    return s.unpack_from('<'+layout, data, offset)
def parse_resources(p):
    d=Path(p).read_bytes()
    pe=t(d,60,'I')[0]
    n=t(d,pe+6,'H')[0]
    optsz=t(d,pe+20,'H')[0]
    dd=pe+24
    kind=t(d,dd,'H')[0]
    res=t(d,dd+(112 if kind==0x20b else 96)+16,'I')[0]
    sections=[t(d,dd+optsz+i*40+8,'IIII') for i in range(n)]
    def offset(rva):
        for vsize, vaddr, size, off in sections:
            if vaddr<=rva<vaddr+max(vsize,size):
                return rva-vaddr+off
        raise ValueError(rva)
    base=offset(res)
    collection={}
    def walk(start, key):
        a,b=t(d,start+12,'HH')
        for i in range(a+b):
            n, where=t(d,start+16+i*8,'II')
            if n&0x80000000:
                w=base+(n&0x7fffffff)
                size=t(d,w,'H')[0]
                n=d[w+2:w+2+2*size].decode('utf-16-le')
            if where&0x80000000:
                walk(base+(where&0x7fffffff), (*key,n))
            else:
                rva,size=t(d,base+where,'II')
                off=offset(rva)
                collection[(*key,n)]=d[off:off+size]
    walk(base,())
    return collection
def ico_chunks(path):
    d=Path(path).read_bytes()
    return [d[start:start+size] for size,start in (t(d,6+i*16+8,'II') for i in range(t(d,4,'H')[0]))]
def groups(r):
    out={}
    for (typ,ident,lang), block in r.items():
        if typ!=14: continue
        out[ident]=[r[3,icon,lang] for icon in [t(block,6+i*14+12,'H')[0] for i in range(t(block,4,'H')[0])]]
    return out
def menu(d):
    ver, skip = t(d,0,'HH')
    if ver!=0: return f'extended:{ver}'
    off=4+skip
    def items():
        nonlocal off
        result=[]
        while True:
            f=t(d,off,'H')[0]; off+=2
            id = None
            if not f&16: id=t(d,off,'H')[0]; off+=2
            e=off
            while t(d,e,'H')[0]: e+=2
            label=d[off:e].decode('utf-16-le')
            off=e+2
            result.append((label,items() if f&16 else id))
            if f&128: return result
    return items()
def check_menu(r, ident, exe):
    resources = [menu(block) for (typ, name, _), block in r.items() if typ == 4 and name == ident]
    assert resources, (exe, "no menu", ident)
    for rows in resources:
        assert isinstance(rows, list) and len(rows) == 1 and isinstance(rows[0][1], list), (exe, ident, rows)
        actions = rows[0][1]
        assert len(actions) == 1 and actions[0][1] == 40008, (exe, "expected only Settings", ident, actions)


def verify(payload):
    product_ico = payload / 'ime.ico'
    source_ico = Path(__file__).resolve().parents[2] / 'windows' / 'ime.ico'
    assert product_ico.read_bytes() == source_ico.read_bytes(), "Installed ICO differs from our product icon"
    expected = ico_chunks(source_ico)
    exe_menu_ids = {
        'KoreanRomanWeaselTIP.dll': (105, 108, 109),
        'x86/KoreanRomanWeaselTIP.dll': (105, 108, 109),
        'KoreanRomanWeaselServer.exe': (105,),
        'KoreanRomanSettings.exe': (),
        'KoreanRomanWeaselStart.exe': (),
    }
    for filename, menus in exe_menu_ids.items():
        resources = parse_resources(payload / filename)
        icons = groups(resources)
        default = 100 if menus else 1
        assert sorted(icons)[0] == default, (filename, "unexpected first icon ID", sorted(icons))
        assert all(chunks == expected for chunks in icons.values()), (filename, "wrong icon group")
        for menu_id in menus:
            check_menu(resources, menu_id, filename)
    print('Installed x86/x64 TIP, server, Settings and startup branded; all native context menus contain only Settings.')


if __name__ == '__main__':
    verify(Path(sys.argv[1]))
