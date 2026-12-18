"""Install an entity-section writer probe in an instrumented copy or check a flight log."""
import json
from pathlib import Path
import re
import sys


def install(root):
    if root.resolve() == Path(__file__).resolve().parents[2] or not (root / '.git').is_dir():
        raise ValueError('use a disposable checkout')
    base = root / 'modules/voidcraft-adapter-vs-client/src/main'
    dest = base / 'java/dev/voidcraft/adapter/vs/client/mixin/SectionProbe.java'
    config = base / 'resources/voidcraft.vs.client.mixins.json'
    mixins = json.loads(config.read_text())
    if 'SectionProbe' in mixins['client'] or dest.exists():
        raise ValueError('already instrumented')
    mixins['client'].append('SectionProbe')
    dest.write_text(Path(__file__).with_name('SectionProbe.java.txt').read_text())
    config.write_text(json.dumps(mixins, indent=2) + '\n')


def check(log):
    rows = re.findall(r'VCSECTION (add|remove) (true|false) (\d+) (.*)', log)
    if not rows or len(rows) != log.count('VCSECTION '):
        raise ValueError('missing or malformed probe')
    violations = [r for r in rows if r[1] == 'false']
    if violations:
        raise ValueError(f'{len(violations)} off-thread mutations, first {violations[0]}')
    if ('ConcurrentModificationException' in log or 'ASCENTTOUR DONE' not in log
            or 'DONE aborted' in log or 'ASCENTTOUR FAILED' in log or 'BUILD SUCCESSFUL' not in log):
        raise ValueError('failed flight')
    print('Client entity section probe active, no off-thread section changes recorded.')


if __name__ == '__main__':
    if sys.argv[1:2] == ['--install']:
        install(Path(sys.argv[2]))
    else:
        check(Path(sys.argv[1]).read_text())
