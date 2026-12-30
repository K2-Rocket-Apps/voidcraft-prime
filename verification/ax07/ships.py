"""Isolated AX-07 check. Use with generated Loom launch files, without concurrent builds."""
from pathlib import Path
import json, shutil, subprocess, tempfile, sys

root = Path(__file__).resolve().parents[2]
build = root / 'build'
run = Path(tempfile.mkdtemp(prefix='axbench-'+sys.argv[1]+'-', dir=build))
game = run / 'client'
game.mkdir()
print(run, flush=True)
if sys.argv[1]=='cosco':
    vs=game/'config/valkyrienskies/vs-core-server.toml'
    vs.parent.mkdir(parents=True, exist_ok=True)
    vs.write_text('shipLoadDistance = 640.0\nshipUnloadDistance = 720.0\n')
classes = run / 'classes-client'
resources = run / 'resources-main'
cp = (build/'ax.cp').read_text()
cfg = (root/'.gradle/loom-cache/launch.cfg').read_text()
for old, new in [(build/'classes/java/client', classes), (build/'resources/main', resources)]:
    shutil.copytree(old, new)
    cp = cp.replace(str(old), str(new))
    cfg = cfg.replace(str(old), str(new))
# Fabric loads classes lazily. A subsequent Gradle build can replace a still-open domain JAR.
# Snapshot all local outputs, including the subproject JARs, before launching.
import os
import zipfile
for entry in cp.split(os.pathsep):
    old = Path(entry)
    if not old.is_relative_to(build) or not old.exists() or old.is_relative_to(run):
        continue
    new = run/'runtime'/old.relative_to(build)
    new.parent.mkdir(exist_ok=True, parents=True)
    if old.is_dir():
        shutil.copytree(old, new)
    else:
        shutil.copyfile(old, new)
        if new.suffix == '.jar':
            with zipfile.ZipFile(new) as archive:
                assert archive.testzip() is None
    cp = cp.replace(str(old), str(new))
    cfg = cfg.replace(str(old), str(new))
(run/'launch.cfg').write_text(cfg)
mod = resources/'fabric.mod.json'
data = json.loads(mod.read_text())
data['entrypoints']['client'].append('dev.voidcraft.adapter.fabric.client.personal.AxShipTour')
# Keep the splash screen from taking desktop focus before the client starts ticking.
data['mixins'].append('axbench.mixins.json')
(resources/'axbench.mixins.json').write_text(json.dumps({
    'required': True, 'minVersion': '0.8', 'package': 'dev.voidcraft.axbench',
    'compatibilityLevel': 'JAVA_17', 'client': ['BackgroundWindow'],
    'injectors': {'defaultRequire': 1}
}))
window = run / 'BackgroundWindow.java'
shutil.copyfile(Path(__file__).with_name('BackgroundWindow.java.txt'), window)
mod.write_text(json.dumps(data))
tour = run/'AxShipTour.java'
shutil.copyfile(Path(__file__).with_name('AxShipTour.java.txt'), tour)
def args(name, tokens):
    path = run / name
    path.write_text('\n'.join('"'+str(t).replace('\\','\\\\')+'"' for t in tokens))
    return '@'+str(path)
subprocess.run(['javac', args('compile.args', ['-proc:none','-classpath',cp,'-d',classes,tour,window])], check=True)
(game/'options.txt').write_text('guiScale:2\nonboardAccessibility:false\npauseOnLostFocus:false\n'
    'renderDistance:5\nsimulationDistance:5\nmaxFps:90\nnarrator:0\ntutorialStep:none\nsoundCategory_master:0.0\n')
opts = ['-Xmx12G' if sys.argv[1]=='cosco' else '-Xmx9G','-XX:ActiveProcessorCount=6','-Dax.ship='+sys.argv[1],'-Dax.preset='+sys.argv[2],'-Dvoidcraft.devCommands=true','-Dvoidcraft.environment=off','-Dvoidcraft.axTrace=true','-Dfabric.dli.config='+str(run/'launch.cfg'),'-Dfabric.dli.env=client',
        '-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient','-cp',cp,
        'net.fabricmc.devlaunchinjector.Main','--gameDir',game,'--username','AXObserver',
        '--width','1280','--height','720']
if '--profile' in sys.argv:
    opts.insert(1,'-XX:StartFlightRecording=filename=ship.jfr,settings=profile,dumponexit=true,maxsize=160m')
with (run/'client.log').open('w') as stream:
    result = subprocess.run(['java',args('client.args',opts)],cwd=game,stdout=stream,
                            stderr=subprocess.STDOUT,timeout=900)
log=(run/'client.log').read_text(errors='replace')
print(log[-460:])
assert result.returncode==0 and log.count("AXBENCH END")==4,run
import re
timed=log.split('AX ABOARD')[0]
for mode in range(4):
    assert re.search(r'AXSHIP target=\d+ mode='+str(mode)+' ',timed),('no ship outcome',mode)
assert min(int(n) for n in re.findall(r'AXBENCH END .*?ticks=(\d+)',timed))>=70
print('PASS',sys.argv[1],run)
