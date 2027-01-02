"""Additional PS-01 loopback cases. Run alongside verification/ps01/scale.py as documented."""
import sys
from pathlib import Path

def verify(env):
    until,cmd=env.until,env.command
    def ticks(n):
        start=len(env.cost())
        until(lambda:len(env.cost())>=start+n)
    def report(*args):
        line=' '.join(map(str,args))
        print(line,flush=True)
        with (env.run/'overlap.txt').open('a') as file:
            file.write(line+'\n')
    cmd("gamerule doMobSpawning false")
    for i,z in enumerate((0.5,1.35)):
        bot=env.Holder(i)
        env.bots.append(bot)
        until(lambda:any(bot.name+" joined the game" in l for l in env.readlog("server")))
        cmd("tp "+bot.name+" 0.5 -60 "+str(z)+" 0 0")
        cmd("item replace entity "+bot.name+" weapon.offhand with voidcraft:personal_shield_projector{voidcraft_aegis:{charge:300000,field:60000}}")
        until(lambda:bot.nonce and bot.field==60000)
        bot.activate()
        until(lambda:bot.enabled)
        ticks(45)
    back,front=env.bots
    def graze(damage):
        cmd('summon arrow 1.18 -59.1 3.6 {Motion:[0.0d,0.0d,-1.25d],NoGravity:1b,damage:'+str(damage)+'d}')
        ticks(6)
        report('Grazing arrow',damage,'front',front.paid,front.field,'rear',back.paid,back.field)
    cmd('gamemode creative PSBot01')
    ticks(7)
    graze(1.0)
    assert front.paid==[] and back.paid==[4]
    cmd('gamemode spectator PSBot01')
    ticks(7)
    graze(1.0)
    assert front.paid==[] and back.paid==[4,4]
    cmd('gamemode survival PSBot01')
    until(lambda:front.nonce and not front.enabled)
    front.activate(2)
    until(lambda:front.enabled and back.field==60000)
    ticks(40)
    assert front.field==60000 and back.field==60000
    graze(20.5)
    assert front.paid==[44] and front.field==16000 and back.field==60000
    graze(10.0)
    assert front.paid==[44,16] and back.paid==[4,4,6]
    assert front.field==0 and back.field==54000
    report('Both Survival fields intercepted one 22 EU arrow in physical order. Total absorbed',16+6)
    for b in env.bots: cmd('data get entity '+b.name+' Health')
    ticks(5)
    for b in env.bots:
        rows=[l for l in env.readlog('server') if b.name+' has the following entity data: ' in l]
        assert rows[-1].endswith('20.0f'),rows
        report(rows[-1])
    report("PASS")

if __name__=='__main__':
    import runpy,types
    fixture=types.ModuleType('lifecycle')
    fixture.verify=verify
    sys.modules['lifecycle']=fixture
    sys.argv.append('--lifecycle')
    runpy.run_path(str(Path(__file__).with_name('scale.py')),run_name='__main__')
