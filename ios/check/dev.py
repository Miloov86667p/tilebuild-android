import json,subprocess
d=json.loads(subprocess.check_output(['xcrun','simctl','list','devices','available','-j']))['devices']
l=[(k,x['name'],x['udid']) for k,v in d.items() if 'iOS' in k for x in v if x['name'].startswith('iPhone')]
def key(t):
    v=[int(n) for n in t[0].split('iOS-')[-1].split('-')];return (v, t[1] in('iPhone 16','iPhone 17','iPhone 16 Pro','iPhone 17 Pro'))
l.sort(key=key);import sys;print(l[-1],file=sys.stderr);print(l[-1][2])
