"""PS-01 isolated two-client check. Use with generated Loom launch files, without concurrent builds."""
from pathlib import Path
import json, re, shutil, socket, subprocess, tempfile, sys

import time
root = Path(__file__).resolve().parents[2]
build = root / 'build'
run = Path(tempfile.mkdtemp(prefix='pslive-', dir=build))
game = run / 'client'
game.mkdir()
print(run, flush=True)
classes = run / 'classes-client'
resources = run / 'resources-main'
cp = (build/'ps.cp').read_text()
cfg = (root/'.gradle/loom-cache/launch.cfg').read_text()
for old, new in [(build/'classes/java/client', classes), (build/'resources/main', resources)]:
    shutil.copytree(old, new)
    cp = cp.replace(str(old), str(new))
    cfg = cfg.replace(str(old), str(new))
(run/'launch.cfg').write_text(cfg)
mod = resources/'fabric.mod.json'
data = json.loads(mod.read_text())
data['entrypoints']['client'].append('dev.voidcraft.adapter.fabric.client.personal.AegisTour')
# Keep the splash screen from taking desktop focus before the client starts ticking.
data['mixins'].append('axbench.mixins.json')
(resources/'axbench.mixins.json').write_text(json.dumps({
    'required': True, 'minVersion': '0.8', 'package': 'dev.voidcraft.axbench',
    'compatibilityLevel': 'JAVA_17', 'client': ['BackgroundWindow','Grab'],
    'injectors': {'defaultRequire': 1}
}))
window = run / 'BackgroundWindow.java'
shutil.copyfile(root/'verification/ax07/BackgroundWindow.java.txt', window)
grab=run/'Grab.java'
shutil.copyfile(Path(__file__).with_name('Grab.java.txt'),grab)
(build/'psrun.txt').write_text(str(run))
mod.write_text(json.dumps(data))
tour = run/'AegisTour.java'
shutil.copyfile(Path(__file__).with_name('AegisTour.java.txt'), tour)
def args(name, tokens):
    path = run / name
    path.write_text('\n'.join('"'+str(t).replace('\\','\\\\')+'"' for t in tokens))
    return '@'+str(path)
subprocess.run(['javac',args('compile.args',['-proc:none','-classpath',cp,'-d',classes,tour,window,grab])],check=True)
with socket.socket() as listener:
    listener.bind(('127.0.0.1',0))
    port = listener.getsockname()[1]
server = run/'server'
server.mkdir()
(server/'eula.txt').write_text('eula=true\n')
(server/'server.properties').write_text(f'server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\n'
    'enforce-secure-profile=false\nlevel-type=minecraft:flat\nspawn-protection=0\nview-distance=4\n'
    'simulation-distance=4\nmax-players=2\ndifficulty=peaceful\npvp=true\n')
procs=[]
def launch(name,env,folder,classpath,params,flags):
    jvm=['-Xmx3G','-XX:ActiveProcessorCount=4','-Dvoidcraft.devCommands=true','-Dvoidcraft.bridgeDiagnostics=true',
        '-Dfabric.dli.config='+str(root/'.gradle/loom-cache/launch.cfg' if env=='server' else run/'launch.cfg'),'-Dfabric.dli.env='+env,
        '-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.Knot'+env.title(),
        *flags,'-cp',classpath,'net.fabricmc.devlaunchinjector.Main',*params]
    proc=subprocess.Popen(['java',args(name+'.args',jvm)],cwd=folder,stdout=(run/(name+'.log')).open('w'),
            stderr=subprocess.STDOUT,stdin=subprocess.PIPE)
    procs.append(proc)
    return proc
def wait(check,timeout=420):
    start=time.monotonic()
    while not check():
        if any(proc.poll() is not None for proc in procs) or time.monotonic()-start>timeout:
            raise RuntimeError('Check failed, see '+str(run))
        time.sleep(.3)
def command(line):
    host.stdin.write((line+'\n').encode())
    host.stdin.flush()
    time.sleep(.25)
try:
    host=launch('server','server',server,(build/'ps.cp').read_text(),['nogui'],[])
    wait(lambda:'Done (' in (run/'server.log').read_text(errors='replace'))
    (run/'listening').touch()
    for name,user in [('client','AegisPilot'),('observer','AegisLens')]:
        folder=run/name
        folder.mkdir(exist_ok=True)
        (folder/'options.txt').write_text('guiScale:2\nonboardAccessibility:false\npauseOnLostFocus:false\n'
            'renderDistance:4\nsimulationDistance:5\nenableVsync:false\nmaxFps:40\nnarrator:0\ntutorialStep:none\n'
            'soundCategory_master:0.0\n')
        launch(name,'client',folder,cp,['--gameDir',folder,'--username',user,'--width','1280','--height','720'],
               ['-Dax.port='+str(port),'-Dax.shared='+str(run),'-Dax.observer='+str(name=='observer').lower()])
        if name=='client': wait(lambda:(run/'joined1').exists())
    wait(lambda:all((run/x).exists() for x in ('joined1','joined2')))
    for cmd in [
        'gamerule doMobSpawning false','gamerule sendCommandFeedback false','time set 18000',
        'tp AegisPilot 0.5 -60 0.5 0 0','tp AegisLens 0.5 -60 6.5 180 6',
        'execute as AegisPilot at @s run function voidcraft:ax07_range','kill @e[type=minecraft:iron_golem]',
        'tp AegisPilot 0.5 96 0.5 0 0','tp AegisLens 0.5 96 6.5 180 6',
        'gamemode survival @a','item replace entity AegisPilot weapon.mainhand with voidcraft:phaser_pistol',
        'item replace entity AegisPilot weapon.offhand with voidcraft:personal_shield_projector',
        'give AegisPilot voidcraft:phaser_power_pack',
        'item replace entity AegisLens hotbar.0 with voidcraft:phaser_pistol',
        'item replace entity AegisLens hotbar.1 with voidcraft:annihilator_player',
        'give AegisLens voidcraft:phaser_power_pack']:
        command(cmd)
    time.sleep(3)
    (run/'roll').touch()
    wait(lambda:(run/'arrow').exists())
    command('summon minecraft:arrow 0.5 97 4.5 {Motion:[0.0d,0.0d,-1.35d],damage:2.0d}')
    wait(lambda:(run/'blast').exists())
    command('summon minecraft:tnt 0.5 96 4.5 {Fuse:10s}')
    wait(lambda:all((run/x).exists() for x in ('end1','end2')))
    command('data get entity AegisPilot Health')
    command('data get entity AegisPilot Inventory')
    (run/'stop').touch()
    time.sleep(3)
    command('stop')
    for p in procs: p.wait(timeout=45)
    log=(run/'server.log').read_text(errors='replace')
    assert log.count('PS01 absorbed=')>=3,run
    assert re.search(r'PS01 absorbed=.*state=(?:COLLAPSED|OVERHEATED)',log),run
    print('Confirmed field contacts and collapse',run)
finally:
    for p in procs:
        if p.poll() is None:
            if p==procs[0]:
                command('stop')
                try: p.wait(timeout=15)
                except subprocess.TimeoutExpired: p.terminate()
            else: p.terminate()
