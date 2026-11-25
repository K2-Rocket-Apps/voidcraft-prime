"""Build the development-only server or client witness with Loom's named development classpath."""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

SOURCE = Path(__file__).resolve().parent


def build(role, directory, classpath):
    directory.mkdir(parents=True, exist_ok=True)
    client = role == 'client'
    classes = (['FleetObserver', 'ObserverTraffic'] if client else
               ['FleetTiming', 'CarrierTrace', 'WitnessSelection', 'DecompressionWireTrace', 'BayPumpTrace',
                'SpaceArrivalTrace'])
    with tempfile.TemporaryDirectory() as scratch:
        temporary = Path(scratch)
        out = temporary / 'classes'
        out.mkdir()
        sources = []
        for name in classes:
            target = temporary / (name + '.java')
            shutil.copyfile(SOURCE / (name + '.java.txt'), target)
            sources.append(str(target))
        args = temporary / 'javac.args'
        args.write_text('\n'.join('"' + arg + '"' for arg in
                                  ['-proc:none', '-cp', classpath, '-d', str(out), *sources]))
        subprocess.run([str(Path(os.environ.get('JAVA_HOME', '/usr')) / 'bin/javac'), '@' + str(args)], check=True)
        mod = dict(schemaVersion=1, id='bastion_drone_witness', version='1', environment=role,
                   name='Bastion repair-drone observer', mixins=['witness.mixins.json'])
        mixin = dict(required=True, package='dev.voidcraft.evidence.drone.mixin', compatibilityLevel='JAVA_17',
                     injectors=dict(defaultRequire=1))
        if client:
            mod['entrypoints'] = dict(client=['dev.voidcraft.evidence.drone.FleetObserver'])
            mixin['client'] = ['ObserverTraffic']
        else:
            mixin['mixins'] = ['FleetTiming', 'CarrierTrace', 'DecompressionWireTrace', 'BayPumpTrace',
                               'SpaceArrivalTrace']
        with zipfile.ZipFile(directory / 'bastion-drone-witness.jar', 'w', zipfile.ZIP_DEFLATED) as jar:
            jar.writestr('fabric.mod.json', json.dumps(mod))
            jar.writestr('witness.mixins.json', json.dumps(mixin))
            for entry in out.rglob('*.class'):
                jar.write(entry, entry.relative_to(out))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('role', choices=('client', 'server'))
    parser.add_argument('mods_dir', type=Path)
    parser.add_argument('classpath_file', type=Path)
    options = parser.parse_args()
    build(options.role, options.mods_dir, options.classpath_file.read_text().strip())
