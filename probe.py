# Checks which roads the public Valhalla server uses for a scooter in Taiwan. Public landmarks only.
import json, time, urllib.request, urllib.error, collections
P = {
 'taipei_main': (25.0478,121.5170), 'tamsui': (25.1677,121.4450), 'bitan': (24.9578,121.5370), 'dahu_park': (25.0838,121.6022),
 'keelung': (25.1319,121.7387), 'taoyuan': (24.9892,121.3137), 'taichung': (24.1369,120.6850), 'changhua': (24.0817,120.5385),
 'kaohsiung': (22.6394,120.3025), 'tainan': (22.9971,120.2126), 'banqiao': (25.0143,121.4637), 'sanchong': (25.0556,121.4843), 'cks_hall': (25.0347,121.5218), 'qingshui': (24.2640,120.5690), 'hsinchu': (24.8016,120.9717)}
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
def decode(s):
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
    return pts
def walk(shape, costing, match='edge_walk'):
    return ask('trace_attributes', {'encoded_polyline':shape,'shape_match':match,'costing':costing,
      'filters':{'attributes':['edge.road_class','edge.names','edge.use','edge.length','edge.way_id','edge.begin_shape_index','edge.end_shape_index'],'action':'include'}})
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

def osm(es):
    ids = sorted({e['way_id'] for e in es}); tags = {}
    for k in range(0, len(ids), 200):
        q = urllib.request.Request('https://api.openstreetmap.org/api/0.6/ways.json?ways='+','.join(map(str,ids[k:k+200])), headers={'User-Agent':H['User-Agent']})
        for w in json.load(urllib.request.urlopen(q, timeout=30))['elements']: tags[w['id']] = w.get('tags', {})
    out = []
    for e in es:
        t = tags.get(e['way_id'], {})
        why = [k+'='+t[k] for k in ('moped','motorcycle','motor_vehicle','access','vehicle') if t.get(k) in ('no','private')]
        if '<= 250' in t.get('motorcycle:conditional','') and t['motorcycle:conditional'].startswith('no'): why.append('cond')
        if t.get('highway','').startswith(('motorway','trunk')): why.append(t['highway'])
        if t.get('motorroad') == 'yes': why.append('motorroad')
        if why: out.append((t.get('name'), t.get('highway'), why, round(e['length'],2)))
    return out
MC = {'use_highways':0,'use_tolls':0,'use_trails':0}
SC = {'top_speed':45}
def line(tag, r):
    s = r['trip']['summary']; return f"  {tag} {s['length']:.1f} km {s['time']/60:.0f} min"

def mid(p, e):
    a, b = p[(e['begin_shape_index']+e['end_shape_index'])//2], p[(e['begin_shape_index']+e['end_shape_index']+1)//2]
    return {'lat': round((a[0]+b[0])/2, 6), 'lon': round((a[1]+b[1])/2, 6)}
first = True
for a, b in [('banqiao','dahu_park'),('sanchong','cks_hall'),('taipei_main','keelung'),('taipei_main','tamsui'),('taichung','changhua')]:
    print(a, '->', b)
    ex = []
    for n in range(4):
        r = route(a,b,'motorcycle',MC,{'exclude_locations':ex} if ex else {})
        if 'trip' not in r: print('   M', n, r); break
        sh = r['trip']['legs'][0]['shape']; p = decode(sh); es = walk(sh,'motorcycle').get('edges', [])
        m = walk(sh,'motor_scooter','map_snap'); ids = {e['way_id'] for e in m.get('edges', [])}
        snap = [e for e in es if e['way_id'] not in ids]
        # ask the server about every way once
        seen = {}; 
        for e in es: seen.setdefault(e['way_id'], e)
        ways = list(seen.values()); banned = set(); missed = 0
        t0 = time.time(); size = 0
        for k in range(0, len(ways), 50):
            l = ask('locate', {'verbose': True, 'locations': [mid(p, e) for e in ways[k:k+50]], 'costing': 'motorcycle'})
            if isinstance(l, dict): print('   locate', str(l)[:200]); break
            size += len(json.dumps(l))
            for e, x in zip(ways[k:k+50], l):
                hit = [y for y in (x.get('edges') or []) if y['edge_info']['way_id'] == e['way_id']]
                if first and hit: print(json.dumps(hit[0])[:1800]); first = False
                if not hit: missed += 1
                elif not any(y['edge']['access']['moped'] for y in hit): banned.add(e['way_id'])
        bad = [e for e in es if e['way_id'] in banned or e['road_class'] in ('motorway','trunk')]
        print(line('M%d'%n, r), 'ways', len(ways), 'locate bytes', size, 'missed', missed)
        print('     snap  ', [(e.get('names',['?'])[0], round(e['length'],2)) for e in snap][:14])
        print('     locate', [(e.get('names',['?'])[0], round(e['length'],2)) for e in bad][:14])
        print('     osm   ', [(x[0], x[2], x[3]) for x in osm(es)][:14])
        if not bad: break
        ex = (ex + [mid(p, e) for e in bad])[:50]
