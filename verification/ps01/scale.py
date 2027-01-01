"""Local PS-01 load test. Dedicated JVM, headless protocol clients and one rendered observer."""
import io, struct, threading, statistics, csv, sys
from capture import (run, root, build, cp, resources, classes, game, server, port, procs, launch, wait,
                     args, subprocess, socket, json, time, Path)
import capture

# This copy of the development mod, including the timing hooks, never goes into remapJar.
mod=resources/'fabric.mod.json'
data=json.loads(mod.read_text())
data['entrypoints'].setdefault('server',[]).append('dev.voidcraft.psbench.Measure')
mod.write_text(json.dumps(data))
measure=run/'Measure.java'
measure.write_text("""package dev.voidcraft.psbench;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.PacketFlow;
public class Measure implements DedicatedServerModInitializer {
    private long start;
    public void onInitializeServer() {
        for (var flow: PacketFlow.values()) {
            ConnectionProtocol.PLAY.getPacketsByIds(flow).int2ObjectEntrySet().forEach(e ->
                System.out.println("PS_ID " + e.getIntKey() + " " + e.getValue().getSimpleName()));
        }
        ServerTickEvents.START_SERVER_TICK.register(s -> start=System.nanoTime());
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            var rt=Runtime.getRuntime();
            System.out.println("PS_COST " + (System.nanoTime()-start) + " " + (rt.totalMemory()-rt.freeMemory()));
        });
    }
}
""")
subprocess.run(['javac',args('timing.args',['-proc:none','-classpath',cp,'-d',classes,measure])],check=True)
props=server/'server.properties'
props.write_text(props.read_text().replace('max-players=2','max-players=52')
                 .replace('difficulty=normal','difficulty=peaceful')+
                 'network-compression-threshold=-1\nspawn-protection=0\n')
def vi(n):
    return bytes([n]) if n<128 else bytes([(n&127)|128])+vi(n>>7)
def var(stream):
    n=0
    for k in range(5):
        b=stream.read(1)
        if not b: raise EOFError()
        n |= (b[0]&127)<<(k*7)
        if b[0]<128: return n
    raise ValueError("bad varint")
def string(s):
    data=s.encode()
    return vi(len(data))+data
ids={}
bots=[]
shutting_down=False
class Holder:
    def __init__(self,i):
        self.name=f'PSBot{i:02d}'
        self.sock=socket.create_connection(('127.0.0.1',port),timeout=90)
        self.stream=self.sock.makefile('rb')
        self.rx=self.tx=self.hits=self.field=self.changes=0
        self.nonce=None
        self.closed=self.enabled=False
        self.paid=[]
        self.disclosed={}
        self.withdrawn=set()
        self.publicFrames=0
        self.charge=self.heat=self.lock=0
        self.failure=None
        threading.Thread(target=self.run,daemon=True).start()
    def send(self,pid,data):
        packet=vi(pid)+data
        wire=vi(len(packet))+packet
        self.sock.sendall(wire)
        self.tx+=len(wire)
    def custom(self,key,data):
        self.send(ids['ServerboundCustomPayloadPacket'],string(key)+data)
    def run(self):
        try:
            self.send(0,vi(763)+string('127.0.0.1')+struct.pack('>H',port)+vi(2))
            self.send(0,string(self.name)+b'\0')
            play=False
            while True:
                size=var(self.stream)
                packet=io.BytesIO(self.stream.read(size))
                self.rx+=size+len(vi(size))
                pid=var(packet)
                if not play:
                    if pid==4: self.send(2,vi(var(packet))+b'\0')
                    elif pid==2: play=True
                    else: raise ValueError((pid,packet.read(180)))
                    continue
                if pid==ids['ClientboundLoginPacket']:
                    self.custom('minecraft:register',b'voidcraft:aegis_state')
                elif pid==ids['ClientboundPlayerPositionPacket']:
                    packet.read(33)
                    self.send(ids['ServerboundAcceptTeleportationPacket'],vi(var(packet)))
                elif pid==ids['ClientboundKeepAlivePacket']:
                    self.send(ids['ServerboundKeepAlivePacket'],packet.read(8))
                elif pid==ids['ClientboundDisconnectPacket']: raise ValueError(packet.read(250))
                elif pid==ids['ClientboundCustomPayloadPacket']:
                    key=packet.read(var(packet))
                    data=packet.read()
                    if key!=b'voidcraft:aegis_state': continue
                    if len(data) in (20,21) and getattr(self,'owner',None)==data[:20]:
                        self.nonce=None
                        self.enabled=False
                    if len(data) in (20,21):
                        self.disclosed.pop(data[:20],None)
                        self.withdrawn.add(data[:20])
                        continue
                    if len(data) in (52,80):
                        self.disclosed[data[:20]]=bool(data[21])
                        self.publicFrames+=1
                        continue
                    if len(data) not in (92,120): raise ValueError(('Invalid Aegis payload size',len(data)))
                    self.owner=data[:20]
                    self.enabled=bool(data[21])
                    self.lock=struct.unpack('>i',data[47:51])[0]
                    self.charge,self.heat=struct.unpack('>ii',data[-20:-12])
                    self.nonce=data[-40:-24]
                    self.field=struct.unpack('>i',data[-24:-20])[0]
                    self.changes+=1
                    impact=struct.unpack('>i',data[22:26])[0]
                    if impact>0:
                        self.hits+=1
                        self.paid.append(impact)
        except Exception as e:
            if shutting_down or self.closed: return
            self.failure=repr(e)
            print(self.name,self.failure,flush=True)
    def activate(self,sequence=1,nonce=None):
        self.custom('voidcraft:aegis_action',(nonce or self.nonce)+struct.pack('>q',sequence))
    def close(self):
        self.closed=True
        self.sock.shutdown(socket.SHUT_RDWR)
        self.sock.close()

def readlog(view):
    return (run/(view+'.log')).read_text(errors='replace').splitlines()
def cost():
    return [tuple(map(int,s.split("PS_COST ")[1].split())) for s in readlog('server') if 'PS_COST ' in s]
def command(line):
    capture.command(line)
def healthy(check):
    if any(b.failure for b in bots): raise RuntimeError("Connection lost")
    return check()
def until(check,timeout=90):
    wait(lambda:healthy(check),timeout)
def q95(data):
    return sorted(data)[int(len(data)*.95)]
def frames():
    return [tuple(map(int,s.split('PS_RENDER ')[1].split())) for s in readlog('client') if 'PS_RENDER ' in s]
def sample(n,combat):
    hit0=sum(b.hits for b in bots)
    tx0=sum(b.tx for b in bots)
    rx0=sum(b.rx for b in bots)
    nf=len(frames())
    start=len(cost())
    t0=time.monotonic()
    # Twenty-four ordinary 1 HP arrows cost 48 EU, keeping the field up
    # throughout 1,200 ticks without a refill or touching the regen timer.
    sustained='--sustained' in sys.argv
    count,spacing,damage=(24,50,'0.5d') if sustained and combat else (6,30,'1.0d')
    initial=[b.hits for b in bots]
    for i in range(count):
        if combat:
            command('execute as @a[tag=holder] at @s run summon minecraft:arrow ~ ~1 ~1.45 '
                    '{Motion:[0.0d,0.0d,-1.25d],damage:'+damage+'}')
        until(lambda:len(cost())>=start+(i+1)*spacing)
    elapsed=time.monotonic()-t0
    window=cost()[start:]
    gpu=frames()[nf:]
    hits=sum(b.hits for b in bots)-hit0
    assert len(gpu)>1 and all(b.field>=1000 for b in bots)
    assert not combat or hits>=n*5,(hits,n)
    if sustained and combat:
        for b,prior in zip(bots,initial):
            assert b.hits-prior==count and b.paid[prior:]==[2]*count,(b.name,b.paid[prior:])
            assert b.enabled and b.field==12000,(b.name,b.field)
    ms=[r[0]/1e6 for r in window]
    render=[r[1]/1e6 for r in gpu]
    result=[n,combat,len(ms),statistics.median(ms),q95(ms),max(r[1] for r in window)/1048576,
            (sum(b.rx for b in bots)-rx0)/elapsed,(sum(b.tx for b in bots)-tx0)/elapsed,
            hits,len(gpu)/elapsed,statistics.median(render),q95(render),max(r[2] for r in gpu)/1048576]
    print(result,flush=True)
    with (run/'scale.csv').open('a',newline='') as file: csv.writer(file).writerow(result)

def start():
    capture.host=host=launch('server','server',server,cp,['nogui'],
                             ['-Dfabric.dli.config='+str(run/'launch.cfg'),'-Dvoidcraft.bridgeDiagnostics='+str('--weapons' in sys.argv).lower()])
    wait(lambda:any('Done (' in s for s in readlog('server')))
    for line in readlog('server'):
        if 'PS_ID ' in line:
            no,key=line.split('PS_ID ')[1].split()
            ids[key]=int(no)
    assert 'ClientboundLoginPacket' in ids,ids
    return host

try:
    host=start()
    if '--fleet' in sys.argv:
        from fleet import verify
        verify(sys.modules[__name__])
        sys.exit(0)
    if '--weapons' in sys.argv:
        from weapons import verify
        verify(sys.modules[__name__])
        sys.exit(0)
    if '--lifecycle' in sys.argv:
        from lifecycle import verify
        verify(sys.modules[__name__])
        sys.exit(0)
    (run/'listening').touch()
    (game/'options.txt').write_text('guiScale:2\nonboardAccessibility:false\npauseOnLostFocus:false\n'
        'renderDistance:4\nsimulationDistance:5\nenableVsync:false\nmaxFps:260\nnarrator:0\ntutorialStep:none\n'
        'soundCategory_master:0.0\n')
    launch('client','client',game,cp,['--gameDir',game,'--username','PSWatch','--width','1280','--height','720'],
           ['-Dax.port='+str(port),'-Dax.shared='+str(run),'-Dps.scale=true'])
    wait(lambda:(run/'joined1').exists())
    for s in ['gamerule doMobSpawning false','time set 6000','weather clear','gamemode spectator PSWatch',
              'tp PSWatch 0 -55 26 180 12','gamerule sendCommandFeedback false']:
        command(s)
    (run/'scale.csv').write_text('fields,arrows,ticks,mspt_p50,mspt_p95,server_peak_heap_MiB,holders_in_Bps,holders_out_Bps,contacts,observer_FPS,field_submit_p50_ms,field_submit_p95_ms,client_peak_heap_MiB\n')
    for n in (1,10,25,50):
        offset=len(bots)
        for i in range(offset,n):
            bot=Holder(i)
            bots.append(bot)
            time.sleep(.45)
        until(lambda:sum('joined the game' in s for s in readlog('server'))>=n+1)
        for i in range(offset,n):
            command(f'tp {bots[i].name} {((i+5)%10-4.5)*2.5} -60 {10-i//10*3} 0 0')
        command('tag @a[gamemode=survival] add holder')
        command('item replace entity @a[tag=holder] weapon.offhand with voidcraft:personal_shield_projector{voidcraft_aegis:{charge:300000}}')
        changes=[b.changes for b in bots]
        until(lambda:all(b.nonce and b.changes>changes[i] and b.field==0 for i,b in enumerate(bots)))
        for b in bots: b.activate()
        until(lambda:all(b.field==60000 for b in bots))
        print('All fields live',n,flush=True)
        sample(n,False)
        sample(n,True)
finally:
    shutting_down=True
    if procs and procs[0].poll() is None:
        command('stop')
        try: procs[0].wait(timeout=35)
        except subprocess.TimeoutExpired: procs[0].terminate()
    for p in procs[1:]:
        if p.poll() is None: p.terminate()
