"""Run on a fresh Android 15 CI AVD containing only fixture packages."""
import pathlib, subprocess, re, time, xml.etree.ElementTree as ET
out = pathlib.Path('results')
app = 'com.xiaoli.manager'
manager = 'moe.shizuku.privileged.api'

def adb(*args):
    return subprocess.check_output(['adb', *args], timeout=60)

def shell(*args):
    return adb('shell', *args).decode().strip()

def shot(name):
    (out / (name + '.png')).write_bytes(adb('exec-out','screencap','-p'))

def dump():
    for _ in range(4):
        shell('uiautomator','dump','/sdcard/cloud-screen.xml')
        data = adb('exec-out','cat','/sdcard/cloud-screen.xml')
        if b'</hierarchy>' in data:
            xml = data[data.index(b'<?xml'):data.index(b'</hierarchy>')+12]
            return list(ET.fromstring(xml).iter('node'))
        time.sleep(1)
    raise RuntimeError('UI dump unavailable')

def texts(nodes):
    return [x.get('text','') for x in nodes if x.get('text')]

def click(n):
    x1,y1,x2,y2=map(int,re.findall(r'\d+',n.get('bounds')))
    shell('input','tap',str((x1+x2)//2),str((y1+y2)//2))
    time.sleep(0.6)

def select(label,index=0):
    for _ in range(5):
        ui=dump()
        nodes=[n for n in ui if n.get('text')==label]
        if len(nodes)>index:
            click(nodes[index])
            return
        time.sleep(1)
    raise AssertionError((label,texts(ui)))

def stable():
    for _ in range(9):
        ui=dump()
        allow=[n for n in ui if n.get('package')==manager and n.get('text','').lower() in
               ['allow','allow all the time','always allow','始终允许','允许','总是允许','仅本次允许']]
        if allow:
            click(allow[0]); time.sleep(1); continue
        visible=texts(ui)
        if any('读取失败' in v for v in visible): break
        if not any(('读取' in v or '点此连接' in v) for v in visible) and any('只读' in v for v in visible): break
        time.sleep(1)
    print('visible:',texts(ui)[:36])
    return texts(ui)

def location(side,folder):
    select('位置',side)
    select('Android/'+folder)
    time.sleep(1)
    return stable()

def launch():
    print(shell('am','start','-W','-n',app+'/.MainActivity'))
    time.sleep(2)

try:
    launch()
    old = location(0,'data')
    if '位置' in old:
        old = location(1,'data')
    shot('01-before')
    print('Baseline UID mismatch:',sum('does not match UID' in s for s in old))
    print(adb('install','-r','-t','app/build/outputs/apk/debug/app-debug.apk'))
    launch()
    location(0,'data')
    result=location(1,'data')
    shot('02-after')
    assert result.count(app)==2, result
    assert sum('Android/data' in v and '只读' in v for v in result)==2
    select(app,0)
    time.sleep(1)
    print('Nested:',texts(dump())[:25])
    select('files')
    select('cloud-check')
    nested=stable()
    shot('03-nested')
    assert 'readme.txt' in nested and app in nested
    select('上级',0)
    both=location(1,'obb')
    shot('04-obb')
    assert any('Android/obb' in v and '只读' in v for v in both)
    assert app in both and 'cloud-check' in both and not any('读取失败' in v for v in both)
    print('CLOUD SMOKE PASS')
finally:
    shot('last')
    print(shell('logcat','-b','crash','-d')[-1400:])
