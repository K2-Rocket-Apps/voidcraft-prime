"""Invoked by scale.py --lifecycle. Real local protocol sessions and two JVM boots."""
import struct

def verify(env):
    command, until = env.command, env.until
    results = env.run / "lifecycle.txt"
    def passed(case, *values):
        line = " ".join(map(str,(case, *values)))
        print(line, flush=True)
        with results.open("a") as f:
            f.write(line + "\n")
    def join():
        player = env.Holder(0)
        env.bots.append(player)
        until(lambda: player.nonce is not None)
        return player
    def ticks(n):
        start=len(env.cost())
        until(lambda:len(env.cost())>=start+n)
    def close_all():
        for h in env.bots: h.close()
        env.bots.clear()
        until(lambda: any("PSBot00 left the game" in s for s in env.readlog("server")))
        ticks(5)
    first=env.Holder(0)
    env.bots.append(first)
    until(lambda:any("PSBot00 joined" in s for s in env.readlog("server")))
    stack="voidcraft:personal_shield_projector{voidcraft_aegis:{charge:300000,field:60000}}"
    command("gamerule doMobSpawning false")
    command("tp PSBot00 0.5 -60 0.5 0 0")
    command("item replace entity PSBot00 weapon.offhand with "+stack)
    until(lambda:first.nonce and first.field==60000)
    old=first.nonce
    first.activate()
    until(lambda:first.enabled and first.charge==295000)
    ticks(10)
    first.activate()
    ticks(30)
    assert first.enabled and first.charge<=295000
    passed("Rejected duplicate activation after rate limit", first.charge)
    # No target body at x=1.23. The near side of the field is the only contact.
    arrow=" {Motion:[0.0d,0.0d,-1.35d],damage:2.0d}"
    command("setblock 1 -59 2 stone")
    command("summon arrow 1.23 -58.95 3.6"+arrow)
    ticks(5)
    assert not first.paid
    command("kill @e[type=arrow]")
    command("setblock 1 -59 2 air")
    command("summon arrow 1.23 -58.95 3.6"+arrow)
    until(lambda:first.paid==[5],10)
    assert first.field==55000
    after_graze=first.field+first.charge
    passed("Wall precedence and unblocked graze",first.field)
    command("summon arrow 0.5 -58.95 0.8 {Motion:[0.0d,0.0d,1.35d],damage:2.0d}")
    ticks(6)
    assert first.paid==[5]
    passed("Outgoing arrow left the field")
    # Vanilla action SWAP_ITEM_WITH_OFFHAND. The stack moves without a creative copy.
    def swap(h):
        h.send(env.ids["ServerboundPlayerActionPacket"],env.vi(6)+bytes(10))
    swap(first)
    ticks(7)
    # A busy JVM can run more than the 60 tick regen delay between two socket reads.
    # Any recovered field must have been paid for by the same cell.
    assert first.field+first.charge<=after_graze and first.charge<295000
    passed("Hand swap conserved combined charge and integrity",after_graze,first.field+first.charge)
    before=first.charge
    first.send(env.ids["ServerboundSetCarriedItemPacket"],struct.pack(">h",1))
    until(lambda:first.nonce is None,8)
    first.send(env.ids["ServerboundSetCarriedItemPacket"],struct.pack(">h",0))
    until(lambda:first.nonce is not None,8)
    assert not first.enabled and first.nonce!=old and first.charge<=before
    first.activate(2,old)
    ticks(8)
    assert not first.enabled
    passed("Slot removal revoked the lease and old nonce",first.charge,first.field)
    first.activate()
    until(lambda:first.enabled)
    ticks(40)
    command("execute in minecraft:the_nether run tp PSBot00 0.5 140 0.5")
    until(lambda:not first.enabled and first.nonce is not None)
    before=first.charge
    token=first.nonce
    command("execute in minecraft:overworld run tp PSBot00 0.5 -60 0.5")
    until(lambda:first.nonce and first.nonce!=token)
    assert first.charge==before and not first.enabled
    passed("Round trip through Nether preserved battery",before)
    # A second user connects while the owner is online. Test simultaneous disconnect and reconnect.
    first.activate()
    until(lambda:first.enabled)
    ticks(42)
    peer=env.Holder(1)
    env.bots.append(peer)
    until(lambda:any("PSBot01 joined" in s for s in env.readlog("server")))
    command("tp PSBot01 0.5 -60 3.5 180 0")
    until(lambda:peer.disclosed.get(first.owner),12)
    assert peer.nonce is None and peer.changes==0
    passed("Late join received public state only",peer.publicFrames)
    command("effect give PSBot00 minecraft:invisibility 30 0 true")
    until(lambda:first.owner in peer.withdrawn and first.owner not in peer.disclosed,12)
    public=peer.publicFrames
    ticks(30)
    assert first.enabled and peer.publicFrames==public
    command("effect clear PSBot00 minecraft:invisibility")
    until(lambda:peer.disclosed.get(first.owner),12)
    peer.withdrawn.clear()
    command("tp PSBot01 0.5 -60 70.5 180 0")
    until(lambda:first.owner in peer.withdrawn and first.owner not in peer.disclosed,12)
    public=peer.publicFrames
    ticks(30)
    assert first.enabled and peer.publicFrames==public
    command("tp PSBot01 0.5 -60 3.5 180 0")
    until(lambda:peer.disclosed.get(first.owner),12)
    assert peer.nonce is None and peer.changes==0
    passed("Visibility and distance withdrew state, then reacquired",peer.publicFrames)
    command("team add allies")
    command("team modify allies friendlyFire false")
    command("team join allies @a")
    beforeHits=first.hits
    command("damage PSBot00 3 minecraft:player_attack by PSBot01")
    ticks(6)
    assert first.hits==beforeHits
    command("team leave @a")
    command("damage PSBot00 3 minecraft:player_attack by PSBot01")
    until(lambda:first.hits==beforeHits+1,8)
    assert first.paid[-1]==5
    passed("Friendly fire denied, enemy melee paid",first.paid)
    before=first.charge
    close_all()
    first=join()
    assert not first.enabled and 0<first.charge<=before and first.field<60000
    passed("Concurrent disconnect and reconnect",first.charge,first.field)
    first.activate()
    until(lambda:first.enabled and first.field==60000)
    ticks(65)
    command("summon arrow 0.5 -58.95 2.0 {Motion:[0.0d,0.0d,-1.35d],damage:26.5d,crit:1b}")
    until(lambda:first.paid==[60],8)
    assert first.field==0 and first.heat==100 and first.lock>0
    cell=first.charge
    passed("Critical arrow exhausted the field",cell,first.heat,first.lock)
    first.close()
    env.bots.clear()
    command("stop")
    assert env.procs[0].wait(timeout=50)==0
    env.procs.clear()
    log=env.run/"server.log"
    assert "Encountered an unexpected exception" not in log.read_text(errors="replace")
    log.rename(env.run/"before-restart.log")
    env.start()
    first=join()
    assert first.lock>0 and first.charge==cell and first.field==0 and not first.enabled
    passed("Restart retained battery and recovery lock",first.charge,first.lock)
    old=first.nonce
    command("item replace entity PSBot00 weapon.mainhand with "+stack)
    until(lambda:first.nonce and first.nonce!=old)
    first.activate()
    ticks(10)
    assert not first.enabled and first.charge==300000
    passed("Spare blocked by wearer lock")
    ticks(125)
    first.activate(2)
    until(lambda:first.enabled)
    assert first.charge<=295000
    passed("Spare activated after recovery",first.charge)
    ticks(45)
    assert first.field==60000 and not first.hits
    command("execute at PSBot00 run summon trident ~ ~1.4 ~1.2 "
            "{Motion:[0.0d,0.0d,-0.20d],Trident:{id:'minecraft:trident',Count:1b}}")
    until(lambda:first.paid==[14],10)
    ticks(10)
    assert first.field==46000 and first.hits==1
    command("data get entity @e[type=trident,limit=1] DealtDamage")
    until(lambda:any("following entity data: 1b" in s for s in env.readlog("server")),8)
    passed("Slow trident intercepted once, recoverable entity retained",first.field)
    close_all()
    assert "Encountered an unexpected exception" not in log.read_text(errors="replace")
