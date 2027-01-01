"""Real phaser requests over a pair of loopback Minecraft connections."""
import struct

def verify(env):
    command, until = env.command, env.until
    def ticks(n):
        before=len(env.cost())
        until(lambda:len(env.cost())>=before+n,45)
    def report(*fields):
        line=" ".join(map(str,fields))
        print(line,flush=True)
        with (env.run/"weapons.txt").open("a") as f: f.write(line+"\n")
    command("gamerule doMobSpawning false")
    command("gamerule naturalRegeneration false")
    command("kill @e[type=minecraft:slime]")
    target=env.Holder(0)
    env.bots.append(target)
    until(lambda:any("PSBot00 joined" in line for line in env.readlog("server")))
    ticks(10)
    shooter=env.Holder(1)
    env.bots.append(shooter)
    until(lambda:sum("joined the game" in line for line in env.readlog("server"))>=2)
    command("tp PSBot00 0.5 -60 0.5 0 0")
    command("tp PSBot01 0.5 -60 3.5 180 12")
    command("item replace entity PSBot00 weapon.offhand with voidcraft:personal_shield_projector"
            "{voidcraft_aegis:{charge:300000,field:60000}}")
    until(lambda:target.nonce and target.field==60000)
    target.activate()
    until(lambda:target.enabled)
    ticks(35)
    def action(kind,setting=0):
        shooter.custom("voidcraft:personal_weapon_action",struct.pack(">BBBff",kind,setting,0,180.,12.))
    def hit(mode,expected):
        before=target.hits
        action(3,mode)
        ticks(3)
        if mode==4:
            action(1)
            # One keepalive covers the initial shot and the next 10-tick pulse.
            until(lambda:target.hits>=before+2,12)
            action(2)
            ticks(5)
            count=sum("RIFLE CUTTING 18 EU" in s for s in env.readlog("server"))
            assert count==2 and target.paid[before:]==[18,18],(count,target.paid)
            return
        else:
            action(0)
        until(lambda:target.hits>before,8)
        assert target.paid[before:]==[expected],target.paid
    for family,costs in [("pistol",[4,3,6,12]),("rifle",[8,8,15,22,18])]:
        command(f"item replace entity PSBot01 weapon.mainhand with voidcraft:phaser_{family}")
        for mode,expected in enumerate(costs):
            until(lambda:target.field==60000,18)
            hit(mode,expected)
            if mode==4: expected*=2
            report(family,["stun","low","standard","maximum","cutting"][mode],expected,target.field,target.charge)
            assert target.field==60000-1000*expected
    until(lambda:target.field==60000,18)
    # Three paid maximum shots, each past the rifle's 24 tick cycle and before field regen.
    for expected in (22,22,16):
        hit(3,expected)
        ticks(23)
    assert target.field==0
    command("data get entity PSBot00 Health")
    until(lambda:any("PSBot00 has the following entity data: 16.4f" in s for s in env.readlog("server")),6)
    report("Maximum rifle collapse",target.paid[-3:],"6 EU residual, health 20 to 16.4")
    for h in env.bots: h.close()
    env.bots.clear()
    ticks(5)
