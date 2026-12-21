"""Install timing probes in a disposable development clone after installing the Helm tour."""
import json
from pathlib import Path
import sys


def install(root):
    here = Path(__file__).resolve().parent
    if not (root / '.git').is_dir() or root in here.parents:
        raise SystemExit('Specify a separate disposable checkout')
    config = root / 'modules/voidcraft-bootstrap/src/main/resources/voidcraft.mixins.json'
    target = root / 'modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/mixin'
    watcher = target / 'ChunkWatchMixin.java'
    source = target / 'ShipWeatherMixin.java'
    settings = json.loads(config.read_text())
    text = source.read_text()
    if watcher.exists() or 'ChunkWatchMixin' in settings['mixins'] or 'HELMWEATHER' in text:
        raise SystemExit('Weather probe already installed')
    for token, mark in [
        ('                return new BlockPos(0,', '                System.out.println("HELMWEATHER skipped "+centre.x+" "+centre.z);'),
        ('        return original.call(level, type, pos);', '        if (ship != null) System.out.println("HELMWEATHER resident");'),
        ('            return level.registryAccess()', '            System.out.println("HELMWEATHER sentinel");'),
    ]:
        if text.count(token) != 1:
            raise SystemExit('Unexpected weather source')
        text = text.replace(token, mark + '\n' + token)
    settings['mixins'].append('ChunkWatchMixin')
    watcher.write_text((here / 'ChunkWatchMixin.java.txt').read_text())
    source.write_text(text)
    config.write_text(json.dumps(settings, indent=2) + '\n')


if __name__ == '__main__':
    install(Path(sys.argv[1]).resolve())
