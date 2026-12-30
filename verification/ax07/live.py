"""Isolated AX-07 check. Use with generated Loom launch files, without concurrent builds."""
from pathlib import Path
import json, re, shutil, socket, subprocess, tempfile, sys

players = '--player' in sys.argv

root = Path(__file__).resolve().parents[2]
build = root / 'build'
run = Path(tempfile.mkdtemp(prefix='axfilm-', dir=build))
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
data['entrypoints']['client'].append('dev.voidcraft.adapter.fabric.client.personal.AxLiveTour')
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
tour = run/'AxLiveTour.java'
shutil.copyfile(Path(__file__).with_name('AxLiveTour.java.txt'), tour)
def args(name, tokens):
    path = run / name
    path.write_text('\n'.join('"'+str(t).replace('\\','\\\\')+'"' for t in tokens))
    return '@'+str(path)
subprocess.run(['javac', args('compile.args', ['-proc:none','-classpath',cp,'-d',classes,tour,window])], check=True)
(game/'options.txt').write_text('guiScale:2\nonboardAccessibility:false\npauseOnLostFocus:false\n'
    'renderDistance:5\nsimulationDistance:5\nmaxFps:60\nnarrator:0\ntutorialStep:none\nsoundCategory_master:0.0\n')
opts = ['-Xmx4G','-Dvoidcraft.axTrace=true','-Dfabric.dli.config='+str(run/'launch.cfg'),'-Dfabric.dli.env=client',
        '-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient','-cp',cp,
        'net.fabricmc.devlaunchinjector.Main','--gameDir',game,'--username','AXObserver',
        '--width','1280','--height','720']
observer = run/'observer'
observer.mkdir()
shutil.copyfile(game/'options.txt',observer/'options.txt')
with socket.socket() as listener:
    listener.bind(('127.0.0.1',0))
    port = listener.getsockname()[1]
opts[1:1] = ['-Dax.port='+str(port),'-Dax.shared='+str(run)]
if players:
    opts[1:1] = ['-Dax.players=true', '-Dvoidcraft.bridgeDiagnostics=true']
    if '--film' in sys.argv:
        opts.insert(1, '-Dax.film=true')
peer = [observer if arg==game else 'AXCamera' if arg=='AXObserver' else arg for arg in opts]
peer.insert(1,'-Dax.observer=true')
with (run/'client.log').open('w') as stream, (run/'observer.log').open('w') as second:
    camera = subprocess.Popen(['java',args('observer.args',peer)],cwd=observer,
                              stdout=second,stderr=subprocess.STDOUT)
    try:
        result = subprocess.run(['java',args('client.args',opts)],cwd=game,stdout=stream,
                                stderr=subprocess.STDOUT,timeout=420)
        camera.wait(timeout=35)
    finally:
        if camera.poll() is None:
            camera.terminate()
log = (run/'client.log').read_text(errors='replace')
print(log[-850:])
assert result.returncode == 0 and 'AX LIVE DONE' in log,run
if players:
    peer_log = (run/'observer.log').read_text(errors='replace')
    assert camera.returncode == 0 and 'AX LIVE DONE' in peer_log
    assert 'AX MENU PASS' in log and 'AX GRANT PASS' in log
    assert 'AX SWAP PASS' in peer_log
    dev, log = log.split('AX NONOP BEGIN')
    assert dev.count('AX07 discharge PENETRATOR') == 1
    assert (run/'locked').exists()
    for mode in ['PENETRATOR', 'SCATTER', 'HEAVY_BEAM', 'SUPER_TORPEDO']:
        assert log.count('AX07 '+mode+' FIRE') == 1, mode
        assert 'AX07 '+mode+' IMPACT' in log, mode
        assert mode.lower()+'.fire' in log, mode
        assert 'AX PAID '+mode in peer_log, mode
    hits = re.findall(r'PERSONNEL minecraft:iron_golem .*? took (\d+) EU .*?health ([.\d]+) -> ([.\d]+)', log)
    assert [int(eu) for eu, _, _ in hits[:10]] == [30, 6, 6, 6, 6, 6, 8, 8, 8, 44], hits
    for eu, before, after in hits[:10]:
        assert abs(float(before)-float(after)-int(eu)*.6) < .01, (eu,before,after)
    assert log.count('AX07 SCATTER RAY') == 5
    assert log.count('AX07 HEAVY_BEAM RAY') == 3
    assert 'AX07 discharge' not in log
    assert 'could not be read' not in log and 'GL ERROR' not in log
    for weapon in ('pistol', 'rifle'):
        for pose in ('', '-fire', '-aim', '-max'):
            assert (game/'screenshots'/(weapon+pose+'.png')).exists()
        assert (observer/'screenshots'/('side-'+weapon+'.png')).exists()
        assert 'PHASER shot #' in log and weapon.upper()+' STANDARD' in log and weapon.upper()+' MAXIMUM' in log
    print('Verified access, AX-07 hit damage and energy, both phasers and remote captures',run)
    sys.exit()
assert 'AX RECOVERED' in log and 'AX HOT UNLIMITED' in log
log, stress = log.split("AX STRESS BEGIN")
assert 'AX DENIED' in stress and stress.count('AX07 HEAVY_BEAM FIRE')==3
assert 'AX07 SUPER_TORPEDO IMPACT' in stress
assert stress.count('AX07 HEAVY_BEAM SWITCH')+stress.count('AX07 SCATTER SWITCH')>=2
assert ' RELOAD ' not in log and 'AX07 paid ' not in log
assert 'AX07 HEAVY_BEAM CHARGE' in stress
rapid=[int(t) for t in re.findall(r'AX07 discharge PENETRATOR tick=(\d+) delay=\d+ heat=100', stress)]
assert len(rapid)>=5 and any(b-a==1 for a,b in zip(rapid,rapid[1:])),rapid
print('Heat 100, no cell or capacitor, server ticks',rapid)
assert ' CHARGE ' not in '\n'.join(l for l in log.splitlines() if 'AX07 ' in l)
assert log.count('FILM FIRE ')==8
for mode in ['PENETRATOR','SCATTER','HEAVY_BEAM','SUPER_TORPEDO']:
    for stage in ['FIRE','IMPACT']:
        assert f'AX07 {mode} {stage}' in log,(mode,stage)
assert log.count('AX07 PIERCED PENETRATOR')==2
assert log.count('AX07 SUPER_TORPEDO IMPACT')==2
assert log.count('AX07 HEAVY_BEAM IMPACT')==2
assert log.count('AX07 SCATTER RAY')==10
assert log.count('AX07 discharge ')==8
assert log.count('scatter.impact')==2
assert 'GL ERROR' not in log
peer_log = (run/'observer.log').read_text(errors='replace')
assert camera.returncode==0 and 'AX LIVE DONE' in peer_log
for mode in ['penetrator','scatter','heavy_beam','super_torpedo']:
    for cue in ['fire','switch','impact','cool']:
        expected = 1 if (mode,cue)==('penetrator','switch') else 2
        assert peer_log.count(f'{mode}.{cue}')>=expected,(mode,cue)
print('Verified server events, first-person and remote observer',run)
