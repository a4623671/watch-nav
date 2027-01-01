# Checks which roads the public Valhalla server uses for a scooter in Taiwan. Public landmarks only.
import json, time, urllib.request, urllib.error, collections
P = {
 'taipei_main': (25.0478,121.5170), 'tamsui': (25.1677,121.4450), 'bitan': (24.9578,121.5370), 'dahu_park': (25.0838,121.6022),
 'keelung': (25.1319,121.7387), 'taoyuan': (24.9892,121.3137), 'taichung': (24.1369,120.6850), 'changhua': (24.0817,120.5385),
 'kaohsiung': (22.6394,120.3025), 'tainan': (22.9971,120.2126), 'banqiao': (25.0143,121.4637), 'hsinchu': (24.8016,120.9717)}
PAIRS = [('taipei_main','tamsui'),('bitan','dahu_park'),('taipei_main','keelung'),('taipei_main','taoyuan'),('taichung','changhua'),('kaohsiung','tainan'),('banqiao','dahu_park')]
H = {'User-Agent':'WatchNav/1.1 (personal Amazfit navigation app)','X-Client-Id':'github.com/a4623671/watch-nav','Content-Type':'application/json'}
def ask(path, body):
    time.sleep(1.2)
    try:
        r = urllib.request.urlopen(urllib.request.Request('https://valhalla1.openstreetmap.de/'+path, json.dumps(body).encode(), H), timeout=30)
        return json.load(r)
    except urllib.error.HTTPError as e:
        return {'http': e.code, 'body': e.read().decode()[:300]}
def route(a, b, costing, opts, extra={}):
    return ask('route', {'locations':[{'lat':P[a][0],'lon':P[a][1]},{'lat':P[b][0],'lon':P[b][1]}],'costing':costing,'costing_options':{costing:opts},'directions_type':'maneuvers',**extra})
def edges(r, costing):
    t = ask('trace_attributes', {'encoded_polyline':r['trip']['legs'][0]['shape'],'shape_match':'edge_walk','costing':costing,
      'filters':{'attributes':['edge.road_class','edge.names','edge.use','edge.length','edge.way_id','edge.begin_shape_index','edge.end_shape_index'],'action':'include'}})
    if 'edges' not in t: print('   trace', str(t)[:300]); return []
    return t['edges']
def report(tag, r, costing):
    if 'trip' not in r: print('  ', tag, r); return []
    s = r['trip']['summary']; es = edges(r, costing)
    km = collections.Counter(); names = collections.Counter()
    for e in es:
        c = e.get('road_class'); km[c] += e['length']
        if c in ('motorway','trunk'): names[(c, e.get('use'), '/'.join(e.get('names', [])))] += e['length']
    print('  ', tag, 'km', round(s['length'],1), 'min', round(s['time']/60), 'highway', s.get('has_highway'), {k: round(v,2) for k,v in km.items()})
    for k, v in names.most_common(8): print('       !', k, round(v,2))
    return es
ways = set()
print(ask('status', {'verbose': False}))
for a, b in PAIRS:
    print(a, '->', b)
    report('auto', route(a,b,'auto',{}), 'auto')
    report('scooter', route(a,b,'motor_scooter',{'top_speed':60}), 'motor_scooter')
    r = route(a,b,'motorcycle',{'use_highways':0,'use_tolls':0,'use_trails':0,'top_speed':60}); es = report('mc0', r, 'motorcycle')
    report('mc-hard', route(a,b,'motorcycle',{'use_highways':0,'use_tolls':0,'exclude_highways':True}), 'motorcycle')
    bad = [e for e in es if e.get('road_class') in ('motorway','trunk')]
    for turn in range(3):
        if not bad or 'trip' not in r: break
        s = r['trip']['legs'][0]['shape']
        pts=[]; i=la=lo=0
        while i < len(s):
            v=[]
            for _ in range(2):
                sh=x=0
                while True:
                    c=ord(s[i])-63; i+=1; x|=(c&31)<<sh; sh+=5
                    if c<32: break
                v.append(~(x>>1) if x&1 else x>>1)
            la+=v[0]; lo+=v[1]; pts.append((la/1e6,lo/1e6))
        if turn == 0: ex = []
        for e in bad[:45]:
            m = pts[(e['begin_shape_index']+e['end_shape_index'])//2]
            ex.append({'lat':m[0],'lon':m[1],'search_filter':{'min_road_class':'trunk'}})
        r = route(a,b,'motorcycle',{'use_highways':0,'use_tolls':0,'use_trails':0,'top_speed':60},{'exclude_locations':ex[-50:]})
        es = report('mc-excl%d'%(turn+1), r, 'motorcycle')
        bad = [e for e in es if e.get('road_class') in ('motorway','trunk')]
    W = {e['way_id']: e['length'] for e in es if 'way_id' in e}
    ids = list(W); tags = {}
    for k in range(0, len(ids), 200):
        q = urllib.request.Request('https://api.openstreetmap.org/api/0.6/ways.json?ways='+','.join(map(str,ids[k:k+200])), headers={'User-Agent':H['User-Agent']})
        try:
            for w in json.load(urllib.request.urlopen(q, timeout=30))['elements']: tags[w['id']] = w.get('tags', {})
        except Exception as x: print('   osm', x)
    n = 0
    for i, t in tags.items():
        hit = {k: v for k, v in t.items() if k.startswith(('motorcycle','moped','motorroad','motor_vehicle')) or (k=='highway' and v.startswith(('motorway','trunk')))}
        if hit: print('      osm', t.get('name'), t.get('ref'), t.get('highway'), hit, W.get(i)); n += 1
        if n > 25: break
    print('   ways checked', len(tags))
