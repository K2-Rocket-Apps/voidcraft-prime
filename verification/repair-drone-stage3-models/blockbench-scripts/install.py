import json, sys, os
id_ = sys.argv[1]
kind = sys.argv[2] if len(sys.argv) > 2 else 'entity'
src = '/workspace/repair-drone/stage3/export'
res = '/workspace/repair-drone/repo/modules/voidcraft-client/src/main/resources/assets/voidcraft'
for ext, sub in (('geo', 'geo/' + kind), ('animation', 'animations/' + kind)):
    d = json.load(open(f'{src}/{id_}.{ext}.json'))
    out = f'{res}/{sub}/{id_}.{ext}.json'
    with open(out, 'w', newline='\n') as f:
        json.dump(d, f, indent=2, ensure_ascii=False); f.write('\n')
    print(out, os.path.getsize(out))
g = json.load(open(f'{res}/geo/{kind}/{id_}.geo.json'))['minecraft:geometry'][0]
print(g['description'], len(g['bones']), sum(len(b.get('cubes', [])) for b in g['bones']))
a = json.load(open(f'{res}/animations/{kind}/{id_}.animation.json'))
print({k.split('.')[-1]: (v.get('loop'), v.get('animation_length'), len(v['bones'])) for k, v in a['animations'].items()})
