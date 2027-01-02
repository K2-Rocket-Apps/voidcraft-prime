"""PS-01 isolated two-client check. Use with generated Loom launch files, without concurrent builds."""
from pathlib import Path
import json, re, shutil, socket, subprocess, tempfile, sys

import time,os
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
if '--compile-only' not in sys.argv:
    (build/('pslife.txt' if '--lifecycle' in sys.argv else 'psscale.txt' if Path(sys.argv[0]).name=='scale.py' else 'psrun.txt')).write_text(str(run))
mod.write_text(json.dumps(data))
tour = run/'AegisTour.java'
shutil.copyfile(Path(__file__).with_name('AegisTour.java.txt'), tour)
extras=[]
if Path(sys.argv[0]).name=='scale.py':
    path=resources/'axbench.mixins.json'
    body=json.loads(path.read_text())
    body['client'].append('Submit')
    path.write_text(json.dumps(body))
    extra=run/'Submit.java'
    extra.write_text('''package dev.voidcraft.axbench;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import dev.voidcraft.adapter.fabric.client.personal.AegisTour;
@Mixin(targets="dev.voidcraft.adapter.fabric.client.personal.AegisField", remap=false)
abstract class Submit {
    @Unique private static long before;
    @Inject(method="draw",at=@At("HEAD"))
    private static void enter(CallbackInfo ci){before=System.nanoTime();}
    @Inject(method="draw",at=@At("RETURN"))
    private static void exit(CallbackInfo ci){AegisTour.submit+=System.nanoTime()-before;}
}
''')
    extras.append(extra)
strategic='--endeavour5' in sys.argv
battery=next((s for s in ('beam','nullstar','array','spinal','flak','launcher') if '--'+s in sys.argv),None)
transport='--transport' in sys.argv
turn='--turn' in sys.argv
cloak='--cloak' in sys.argv
course='--course' in sys.argv
warp='--warp' in sys.argv
aboard=warp or cloak or turn or transport or '--endeavour' in sys.argv or strategic or bool(battery)
eva='--eva' in sys.argv
reverse='--reverse' in sys.argv or strategic
if aboard:
    stage=run/'MovingShipStage.java'
    source=(root/'verification/moving-endeavour/MovingShipStage.java.txt').read_text()
    source=source.replace('public final class MovingShipStage {',
        'public final class MovingShipStage implements net.fabricmc.api.DedicatedServerModInitializer {'
        ' public void onInitializeServer() {register(); watchRack();}'
        +(Path(__file__).with_name('Rack.java.txt')).read_text())
    # Reuse the existing operator-only helper, searching once in the test world during setup.
    source=source.replace('ModelPoint local = new ModelPoint(feet.x, feet.y, feet.z);',
        (Path(__file__).with_name('Pad.java.txt' if transport else 'Lane.java.txt')).read_text())
    if warp:
        source=source.replace('if (player.getScoreboardName().equals("AegisPilot")) placeRack(world,lo,hi,lane);','')
    if cloak:
        source=source.replace('if (player.getScoreboardName().equals("AegisPilot")) placeRack(world,lo,hi,lane);',
            '''if (player.getScoreboardName().equals("AegisLens")) {
                var at=frame.toWorld(new ModelPoint(lane.getX()+.5,lane.getY()+36,lane.getZ()+.5));
                player.connection.teleport(at.x(),at.y(),at.z(),0,89);
                System.out.println("MOVING STAGED AegisLens outside "+at);
                return 1;
            }''')
    # The dev spawn command supplies a Voidcraft ship key. The original fixture
    # takes the engine id sent to a client, which can differ after a reload.
    begin=source.index('var key = ships.shipKeyForEngine(')
    source=source[:begin]+('var key = new dev.voidcraft.model.ship.ShipKey('
            'LongArgumentType.getLong(context, "ship")); ')+source[source.index('var handle =',begin):]
    source=source.replace('catch (ReflectiveOperationException failure) {',
        'catch (Exception failure) {failure.printStackTrace();')
    if battery:
        start=source.index('var extent =')
        end=source.index('} catch (Exception failure)',start)
        source=source[:start]+Path(__file__).with_name('Battery.java.txt').read_text()+source[end:]
    stage.write_text(source)
    extras.append(stage)
    data['entrypoints'].setdefault('server',[]).append('dev.voidcraft.bootstrap.gravity.MovingShipStage')
    mod.write_text(json.dumps(data))
if '--disconnect' in sys.argv:
    assert course
    path=resources/'axbench.mixins.json'
    body=json.loads(path.read_text())
    body['server']=['DisconnectWitness']
    path.write_text(json.dumps(body))
    witness=run/'DisconnectWitness.java'
    witness.write_text("""package dev.voidcraft.axbench;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(targets="dev.voidcraft.bootstrap.computer.LumenRuntime", remap=false)
abstract class DisconnectWitness {
    @Unique private volatile Thread game;
    @Inject(method="tick",at=@At("HEAD"))
    private void remember(CallbackInfo ci) {
        if (game==null) game=Thread.currentThread();
    }
    @Inject(method="disconnect",at=@At("RETURN"))
    private void report(dev.voidcraft.model.actor.ActorKey actor, CallbackInfo ci) {
        for (String name:new String[]{"AegisPilot","AegisLens"}) {
            var id=java.util.UUID.nameUUIDFromBytes(("OfflinePlayer:"+name).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (actor.equals(dev.voidcraft.model.actor.ActorKeys.fromUuid(id))) {
                System.out.println("PS_EXIT "+name+" onGameThread="+(Thread.currentThread()==game)+" "
                        +Thread.currentThread().getName());
                return;
            }
        }
        System.out.println("PS_EXIT unknown actor "+actor);
    }
}
""")
    extras.append(witness)
def args(name, tokens):
    path = run / name
    path.write_text('\n'.join('"'+str(t).replace('\\','\\\\')+'"' for t in tokens))
    return '@'+str(path)
subprocess.run(['javac',args('compile.args',['-proc:none','-classpath',cp,'-d',classes,tour,window,grab,*extras])],check=True)
if '--compile-only' in sys.argv: sys.exit(0)
with socket.socket() as listener:
    listener.bind(('127.0.0.1',0))
    port = listener.getsockname()[1]
server = run/'server'
server.mkdir()
if warp:
    (server/'config').mkdir()
    (server/'config/voidcraft-warp.properties').write_text(
        'enabled=true\nseconds_per_light_year=2\narrival_standoff_metres=120000\n')
(server/'eula.txt').write_text('eula=true\n')
(server/'server.properties').write_text(f'server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\n'
    'enforce-secure-profile=false\nlevel-type=minecraft:flat\nspawn-protection=0\nview-distance=4\n'
    'simulation-distance=4\nmax-players=2\ndifficulty=normal\npvp=true\n')
procs=[]
def launch(name,env,folder,classpath,params,flags):
    jvm=['-Xmx3G','-XX:ActiveProcessorCount=4','-Dvoidcraft.devCommands=true','-Dvoidcraft.bridgeDiagnostics=true',
        '-Dfabric.dli.config='+str(root/'.gradle/loom-cache/launch.cfg' if env=='server' else run/'launch.cfg'),'-Dfabric.dli.env='+env,
        '-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.Knot'+env.title(),
        *flags,'-cp',classpath,'net.fabricmc.devlaunchinjector.Main',*params]
    env=os.environ.copy()
    if env.get('PS01_CAPTURE_AUDIO')=='1' and env.get('OS')=='Windows_NT' and name=='client':
        # The OpenAL file sink is private to this child. No desktop loopback or microphone.
        ini=folder/'alsoft.ini'
        ini.write_text('[general]\nchannels=stereo\nsample-type=int16\nfrequency=48000\n'
                       '[wave]\nfile=wearer.wav\n')
        env.update(ALSOFT_DRIVERS='wave',ALSOFT_CONF=str(ini))
    proc=subprocess.Popen(['java',args(name+'.args',jvm)],cwd=folder,env=env,stdout=(run/(name+'.log')).open('w'),
            stderr=subprocess.STDOUT,stdin=subprocess.PIPE)
    procs.append(proc)
    return proc
def wait(check,timeout=420):
    start=time.monotonic()
    while not check():
        if shutil.disk_usage(build).free < 125_000_000:
            raise RuntimeError('Stopping before the capture fills the drive')
        if any(proc.poll() is not None for proc in procs) or time.monotonic()-start>timeout:
            raise RuntimeError('Check failed, see '+str(run))
        time.sleep(.3)
def command(line):
    host.stdin.write((line+'\n').encode())
    host.stdin.flush()
    time.sleep(.25)
if __name__=='__main__':
    try:
        host=launch('server','server',server,cp if aboard or '--disconnect' in sys.argv else (build/'ps.cp').read_text(),['nogui'],
                    ['-Dfabric.dli.config='+str(run/'launch.cfg'),'-Dps.mount='+str(battery)] if aboard or '--disconnect' in sys.argv else [])
        wait(lambda:'Done (' in (run/'server.log').read_text(errors='replace'))
        # Protect both clients while the second JVM starts on a flat slime chunk.
        command('gamerule doMobSpawning false')
        command('kill @e[type=minecraft:slime]')
        (run/'listening').touch()
        for name,user in [('client','AegisPilot'),('observer','AegisLens')]:
            folder=run/name
            folder.mkdir(exist_ok=True)
            (folder/'options.txt').write_text('guiScale:2\nonboardAccessibility:false\npauseOnLostFocus:false\n'
                'renderDistance:4\nsimulationDistance:5\nenableVsync:false\nmaxFps:40\nnarrator:0\ntutorialStep:none\n'
                'soundCategory_music:0.0\nsoundCategory_record:0.0\n'
                'soundCategory_master:'+('0.7' if name=='client' and os.environ.get('PS01_CAPTURE_AUDIO')=='1'
                    and os.name=='nt' else '0.0')+'\n')
            launch(name,'client',folder,cp,['--gameDir',folder,'--username',user,'--width','1280','--height','720'],
                   ['-Dax.port='+str(port),'-Dax.shared='+str(run),'-Dax.observer='+str(name=='observer').lower(),'-Dps.warp='+str(warp).lower(),'-Dps.course='+str(course).lower(),'-Dps.cloak='+str(cloak).lower(),'-Dps.turn='+str(turn).lower(),'-Dps.transport='+str(transport).lower(),'-Dps.aboard='+str(aboard).lower(),'-Dps.eva='+str(eva).lower(),'-Dps.reverse='+str(reverse).lower(),'-Dps.battery='+str(bool(battery)).lower()])
            if name=='client': wait(lambda:(run/'joined1').exists())
        wait(lambda:all((run/x).exists() for x in ('joined1','joined2')))
        for cmd in [
            'gamerule sendCommandFeedback false','time set 18000',
            'tp AegisPilot 0.5 -60 0.5 0 0','tp AegisLens 0.5 -60 6.5 180 6',
            'execute as AegisPilot at @s run function voidcraft:ax07_range','kill @e[type=minecraft:iron_golem]',
            'tp AegisPilot 0.5 96 0.5 0 0','tp AegisLens 0.5 96 6.5 180 6',
            'gamemode survival @a','item replace entity AegisPilot weapon.mainhand with voidcraft:phaser_pistol',
            'item replace entity AegisPilot weapon.offhand with voidcraft:personal_shield_projector',
            'give AegisPilot voidcraft:phaser_power_pack',
            'item replace entity AegisLens hotbar.0 with voidcraft:phaser_pistol',
            'item replace entity AegisLens hotbar.1 with voidcraft:annihilator_player',
            'give AegisLens voidcraft:phaser_power_pack']:
            if course and ('item replace entity AegisPilot' in cmd or 'give AegisPilot' in cmd): continue
            command(cmd)
        if course:
            # Place the nine ingredients separately so all nine SWAP clicks are genuine.
            command('setblock 1 96 0 crafting_table')
            command('tp AegisPilot 0.5 96 0.5 -90 48')
            for i,item in enumerate(('iron_ingot','gold_ingot','iron_ingot','diamond','amethyst_shard',
                                     'diamond','iron_ingot','redstone_block','iron_ingot')):
                command(f'item replace entity AegisPilot hotbar.{i} with minecraft:{item}')
            command('data get entity AegisPilot Inventory')
            (run/'workbench').touch()
            wait(lambda:(run/'crafted').exists(),60)
            command('data get entity AegisPilot Inventory')
            command('item replace entity AegisPilot weapon.mainhand with voidcraft:phaser_pistol')
            command('give AegisPilot voidcraft:phaser_power_pack')
            command('tp AegisPilot 0.5 96 0.5 0 0')
            command('tp AegisLens -6.5 96 6.5 -130 6')
            command('fill -4 91 11 4 96 39 sea_lantern hollow')
            command('fill -3 96 11 3 101 38 air')
            command('fill -3 92 12 3 95 38 water')
        if transport:
            command('item replace entity AegisPilot weapon.mainhand with minecraft:air')
        if reverse:
            command("item replace entity AegisPilot weapon.mainhand with voidcraft:personal_shield_projector")
            command("item replace entity AegisPilot weapon.offhand with voidcraft:phaser_pistol")
        if aboard or eva:
            for slot,part in zip(['head','chest','legs','feet'],['helmet','suit{"voidcraft:air_ticks":16000}','leggings','boots']):
                command(f'item replace entity @a armor.{slot} with voidcraft:space_{part}')
            def serverText():
                return (run/'server.log').read_text(errors='replace')
            if aboard:
                # The original creative deck range was only 12 km from Sol. At
                # Survival dose rates that kills the crew before the first shot.
                command('execute in voidcraft:space run forceload add -1208064 -909120 -1207936 -908880')
                time.sleep(5)
                hull='endeavour5' if strategic else 'thessaly' if battery=='spinal' else 'endeavour'
                command(f'execute in voidcraft:space run voidcraftdev ship spawn {hull} -1208000 100 -909000')
                pattern=r'spawned as ship#(\d+)'
                wait(lambda:re.search(pattern,serverText()) or 'Unknown or incomplete command' in serverText(),270)
                ship=re.search(pattern,serverText())[1]
                time.sleep(20)
                if battery or transport or cloak or warp:
                    command('voidcraftdev helm '+ship+' estop')
                else:
                    command('voidcraftdev helm '+ship+' up')
                    time.sleep(1)
                    command('voidcraftdev helm '+ship+' stop')
                time.sleep(10)
            homeX,homeZ=(-1207960,-909040) if aboard else (-7960,-9040)
            for user,angle,z in [('AegisPilot','0 0',0),('AegisLens','180 6',6)]:
                command(f'execute in voidcraft:space run tp {user} {homeX} 120 {homeZ+z} {angle}')
            if aboard:
                # Bring the ship to cruise before placing the crew. No further helm changes during combat.
                if not (battery or transport or cloak or warp): command('voidcraftdev helm '+ship+' forward')
                # The strategic engines apply much higher thrust. Use a short tap to
                # keep relative motion below the placement handoff's corridor width.
                if not strategic: time.sleep(2)
                if not (battery or transport or cloak or warp): command('voidcraftdev helm '+ship+' idle')
                time.sleep(3)
                command('voidcraftdev inspect flight '+ship)
                if transport:
                    command(f'execute as AegisPilot at @s run movingtest stage {ship} 0 -10 0')
                    console=r'PS_CONSOLE ([-0-9 ]+) BOW ([-0-9 ]+)'
                    wait(lambda:re.search(console,serverText()),30)
                    coords,bow=re.search(console,serverText()).groups()
                    (run/'console').write_text(coords)
                    command('execute in voidcraft:space run voidcraftdev ship spawn strake '+bow)
                    wait(lambda:len(set(re.findall(pattern,serverText())))>=2,220)
                    time.sleep(22)
                for who in ['AegisPilot','AegisLens']:
                    command(f'execute as {who} at @s run movingtest stage {ship} 0 0 0')
                wait(lambda:serverText().count('MOVING STAGED')>=2 or 'error occurred trying' in serverText(),60)
                assert serverText().count('MOVING STAGED')>=2,run
                if battery=='launcher':
                    # A lock-following magazine needs a genuine target ship. Assemble a plate
                    # another 50 m along the bore, past the stone backstop and the wearer.
                    position=re.search(r'PS_MOUNT .*?target=\(([^)]+)\)',serverText())[1]
                    x,y,z=(int(float(c)//1) for c in position.split(','))
                    assert 'aim=WorldVector[x=0.0, y=0.0, z=1.0]' in serverText()
                    command(f'execute in voidcraft:space run forceload add {x-4} {z+46} {x+4} {z+54}')
                    command(f'execute in voidcraft:space run voidcraftdev ship spawnfixture {x} {y} {z+50}')
                    wait(lambda:'assembled Valkyrien Skies ship' in serverText(),60)
                    time.sleep(12)
                    command('voidcraftdev ship list')
                    wait(lambda:'active ships: ' in serverText(),20)
                    active=re.findall('active ships: (.*)',serverText())[-1]
                    target,=set(re.findall(r'ship#(\d+)',active))-{ship}
                command('data get entity AegisPilot Inventory')
                command('data get entity AegisPilot Health')
        time.sleep(3)
        (run/'roll').touch()
        if warp:
            wait(lambda:(run/'live').exists(),120)
            command('data get entity AegisPilot Inventory')
            command('voidcraftdev nav plan '+ship+' confirm voidcraft:centauri fastest')
            time.sleep(3)
            command('voidcraftdev warp '+ship+' arm')
            for i in range(30):
                command('voidcraftdev warp '+ship+' inspect')
                time.sleep(3)
                if 'warp ship#'+ship+': READY' in serverText(): break
            else: raise RuntimeError('Could not arm Endeavour')
            command('voidcraftdev warp '+ship+' confirm')
            time.sleep(2)
            command('voidcraftdev warp '+ship+' engage')
            wait(lambda:'WARP-ARRIVE ship=ship#'+ship in serverText(),180)
            command('voidcraftdev inspect flight '+ship)
            (run/'arrival').touch()
        if cloak:
            wait(lambda:(run/'live').exists(),120)
            for label,mode in [('open',None),('camouflage','camouflage'),('recover','off'),('cloak','cloak'),('visible','off')]:
                if mode:
                    command('voidcraftdev defense '+ship+' stealth '+mode)
                    time.sleep(11)
                command('voidcraftdev inspect defense '+ship)
                (run/label).touch()
                time.sleep(2)
            (run/'finish').touch()
        if turn:
            wait(lambda:(run/'turn').exists(),150)
            command('voidcraftdev helm '+ship+' yawleft')
            until_level=time.monotonic()+65
            while not (run/'level').exists():
                if time.monotonic()>until_level: raise RuntimeError('turn timed out')
                if any(p.poll() is not None for p in procs): raise RuntimeError('lost client while turning')
                command('voidcraftdev inspect flight '+ship)
                time.sleep(.45)
            command('voidcraftdev helm '+ship+' idle')
        if transport:
            wait(lambda:(run/'walk').exists() or (run/'finish').exists(),250)
            if (run/'walk').exists():
                pad=' '.join(format(float(value),'.3f') for value in (run/'source-pad').read_text().split())
                command(f'execute as AegisPilot at @s run movingtest stage {ship} '+pad)
        if battery:
            wait(lambda:(run/'fire').exists(),90)
            mount=re.search(r'PS_MOUNT (\d+)',serverText())[1]
            command(f'voidcraftdev fire {ship} {mount}'+(' '+target if battery=='launcher' else ''))
        if not (aboard or eva):
            wait(lambda:(run/'arrow').exists())
            command('summon minecraft:arrow 0.5 97 4.5 {Motion:[0.0d,0.0d,-1.35d],damage:2.0d}')
            if not course: wait(lambda:(run/'blast').exists())
            if not course: command('tp AegisLens 0.5 96 10.5 180 5')
            if not course: command('execute at AegisPilot run summon minecraft:tnt ~ ~ ~3 {Fuse:10s}')
        def scene_finished():
            if aboard and not battery:
                log=serverText()
                if re.search(r'Aegis(?:Pilot|Lens) (?:died|was (?:slain|killed|vaporised))',log):
                    raise RuntimeError('Crew death during deck run '+str(run))
            return all((run/x).exists() for x in ('end1','end2'))
        wait(scene_finished)
        if aboard: command('voidcraftdev inspect flight '+ship)
        command('data get entity AegisPilot Health')
        command('data get entity AegisPilot Inventory')
        (run/'stop').touch()
        time.sleep(3)
        if host.poll() is None: command('stop')
        for p in procs: p.wait(timeout=45)
        assert host.returncode==0,run
        from evidence import check
        if warp:
            from evidence import crossing
            crossing(run)
        elif course:
            from evidence import movement
            movement(run)
            if '--disconnect' in sys.argv:
                lines=(run/'server.log').read_text(errors='replace')
                exits=[l.split('PS_EXIT ')[-1] for l in lines.splitlines() if 'PS_EXIT ' in l]
                assert sorted(exits)==[name+' onGameThread=true Server thread' for name in ('AegisLens','AegisPilot')],exits
                (run/'disconnect.txt').write_text('\n'.join(exits)+'\n')

        elif cloak:
            from evidence import concealment
            concealment(run)
        elif transport:
            from evidence import transfer
            transfer(run)
        else:
            check(run,aboard,eva,reverse,battery)
            if turn:
                from evidence import turning
                turning(run)
    finally:
        for p in procs:
            if p.poll() is None:
                if p==procs[0]:
                    command('stop')
                    try: p.wait(timeout=15)
                    except subprocess.TimeoutExpired: p.terminate()
                else: p.terminate()
