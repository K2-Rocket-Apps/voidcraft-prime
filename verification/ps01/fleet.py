"""Two local Survival connections through the Fleet Battle kit and real match reset."""
import re


def verify(env):
    command, until = env.command, env.until
    log = env.run / 'server.log'
    output = env.run / 'fleet.txt'

    def passed(*items):
        line = ' '.join(map(str,items))
        print(line,flush=True)
        with output.open('a') as stream:
            stream.write(line+'\n')

    def text():
        return log.read_text(errors='replace')

    def ticks(n):
        start = len(env.cost())
        until(lambda: len(env.cost())>=start+n,120)

    def inventory():
        mark = len(text())
        command('data get entity PSBot00 Inventory')
        pattern = r'PSBot00 has the following entity data: (.+)'
        until(lambda: re.search(pattern,text()[mark:]))
        return re.search(pattern,text()[mark:])[1]

    command('gamerule doMobSpawning false')
    for i in range(2):
        env.bots.append(env.Holder(i))
        until(lambda: text().count('joined the game')>=i+1)
    owner, peer = env.bots
    stack = 'voidcraft:personal_shield_projector'
    command('gamemode survival @a')
    command('item replace entity PSBot00 weapon.offhand with '+stack+'{voidcraft_aegis:{charge:230000,field:60000}}')
    until(lambda: owner.nonce and owner.field==60000)
    owner.activate()
    until(lambda: owner.enabled and owner.charge<=225000)
    ticks(40)
    before = owner.charge
    prior = owner.nonce
    passed('Survival before boarding',before,owner.field)
    command('vcmatch start 1 300')
    until(lambda: 'IDLE -> STAGING' in text())
    until(lambda: 'COUNTDOWN -> LIVE' in text(),850)
    boards = re.findall(r' boarded (.+?) at her .+? console: feet ',text())
    assert len(set(boards))==2,boards
    assert stack not in inventory()
    until(lambda: owner.nonce is None and not owner.enabled)
    passed('Opposite crews boarded, Survival lease withdrawn and projector absent from kit',boards)
    # Operator injection is limited to this throw-away match. A forbidden item in hand cannot issue a lease.
    command('item replace entity PSBot00 weapon.mainhand with minecraft:air')
    command('item replace entity PSBot00 weapon.offhand with '+stack+'{voidcraft_aegis:{charge:300000,field:60000}}')
    assert stack in inventory()
    changes = owner.changes
    owner.activate(2,prior)
    ticks(45)
    assert owner.nonce is None and not owner.enabled and owner.changes==changes
    assert not peer.disclosed.get(owner.owner,False)
    passed('No lease or observer field with a forced projector and the pre-match nonce')
    command('vcmatch abort')
    until(lambda: 'RESETTING -> IDLE' in text(),400)
    until(lambda: owner.nonce is not None and owner.nonce!=prior)
    restored = inventory()
    assert restored.count(stack)==1 and 'VoidcraftMatchItem' not in restored
    assert not owner.enabled and 0<owner.charge<=before and owner.field<=60000
    saved = owner.charge
    owner.activate()
    until(lambda: owner.enabled and owner.charge<=saved-5000)
    passed('One original item restored, paid reactivation',saved,owner.charge)
    assert 'Encountered an unexpected exception' not in text()
    for holder in env.bots:
        holder.close()
