"""Isolated AX-07 check. Use with generated Loom launch files, without concurrent builds."""
from pathlib import Path
import json, os, shutil, subprocess, tempfile

root = Path(__file__).resolve().parents[2]
build = root / 'build'
run = Path(tempfile.mkdtemp(prefix='ax07-', dir=build))
game = run / 'client'
game.mkdir()
print(run, flush=True)
classes = run / 'classes-client'
resources = run / 'resources-main'
cp = (build/'ax.cp').read_text()
cfg = (root/'.gradle/loom-cache/launch.cfg').read_text()
for old, new in [(build/'classes/java/client', classes), (build/'resources/main', resources)]:
    shutil.copytree(old, new)
    cp = cp.replace(str(old), str(new))
    cfg = cfg.replace(str(old), str(new))
(run/'launch.cfg').write_text(cfg)
mod = resources/'fabric.mod.json'
data = json.loads(mod.read_text())
data['entrypoints']['client'].append('dev.voidcraft.adapter.fabric.client.personal.AxTour')
mod.write_text(json.dumps(data))
tour = run/'AxTour.java'
shutil.copyfile(Path(__file__).with_name('AxTour.java.txt'), tour)
def args(name, tokens):
    path = run / name
    path.write_text('\n'.join('"'+str(t).replace('\\','\\\\')+'"' for t in tokens))
    return '@'+str(path)
subprocess.run(['javac', args('compile.args', ['-proc:none','-classpath',cp,'-d',classes,tour])], check=True)
(game/'options.txt').write_text('guiScale:2\nonboardAccessibility:false\npauseOnLostFocus:false\n'
    'renderDistance:5\nsimulationDistance:5\nmaxFps:60\nnarrator:0\ntutorialStep:none\nsoundCategory_master:0.0\n')
opts = ['-Xmx4G','-Dfabric.dli.config='+str(run/'launch.cfg'),'-Dfabric.dli.env=client',
        '-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient','-cp',cp,
        'net.fabricmc.devlaunchinjector.Main','--gameDir',game,'--username','AXObserver',
        '--width','1280','--height','720']
with (run/'client.log').open('w') as stream:
    result = subprocess.run(['java',args('client.args',opts)],cwd=game,stdout=stream,
                            stderr=subprocess.STDOUT,timeout=480)
log = (run/'client.log').read_text(errors='replace')
shots = list((game/'screenshots').glob('*.png'))
print(log[-1100:])
if result.returncode or 'AXTOUR DONE' not in log or len(shots)!=27:
    raise SystemExit('Capture failed. See '+str(run/'client.log'))
print('AX-07 screenshots:',len(shots))
