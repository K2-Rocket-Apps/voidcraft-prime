#!/usr/bin/env python3
"""Issue #742: actual Minecraft F5 screenshots and model-stack witnesses in a disposable integrated world.

Run with no concurrent Gradle work. Temporary entrypoints/mixins affect generated outputs only and are restored.
Windows uses a hidden native OpenGL window; Linux needs DISPLAY. No screenshots are synthesized or edited.
"""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "dev.voidcraft.adapter.fabric.client.bridge."
INIT = """
rootProject { afterEvaluate {
    if (System.getProperty('os.name').toLowerCase().contains('windows')) {
        ['minecraftClientRuntimeLibraries', 'minecraftClientLibraries'].each { name ->
            dependencies.add(name, 'io.netty:netty-transport-native-epoll:4.1.82.Final:linux-x86_64')
        }
    }
    tasks.register('exportGravityLaunch') {
        dependsOn 'clientClasses', 'configureClientLaunch'
        dependsOn rootProject.subprojects.collect { it.tasks.named('jar') }
        doLast {
            def launch = tasks.named('runClient').get()
            rootProject.file('build/gravity-launch.json').text = groovy.json.JsonOutput.toJson([
                classpath: launch.classpath.asPath, jvmArgs: launch.jvmArgs,
                args: launch.args, mainClass: launch.mainClass.get()])
        }
    }
} }
"""


def quote(value):
    return '"' + str(value).replace('\\', '\\\\').replace('"', '\\"') + '"'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--prepare', action='store_true')
    parser.add_argument('--physical-only', action='store_true', help='Run only the three real-physics perspectives')
    parser.add_argument('--out', type=Path, required=True)
    parser.add_argument('--timeout', type=int, default=600)
    args = parser.parse_args()
    out = args.out.resolve()
    if out.exists():
        parser.error('choose a fresh output directory')
    out.mkdir(parents=True)
    java = Path(shutil.which('java'))
    classes = ROOT / 'build/classes/java/client'
    metadata = ROOT / 'build/resources/main/fabric.mod.json'
    resources = ROOT / 'build/resources/client'
    package = classes / 'dev/voidcraft/adapter/fabric/client/bridge'
    backup = None
    process = None
    report = []

    def check(name, passed):
        report.append(('PASS ' if passed else 'FAIL ') + name)
        print(report[-1], flush=True)
        if not passed:
            raise RuntimeError(name)

    try:
        with tempfile.TemporaryDirectory(prefix='voidcraft-f5-') as temp_dir:
            temp = Path(temp_dir)
            if args.prepare:
                init = temp / 'launch.init.gradle'
                init.write_text(INIT, encoding='utf-8')
                wrapper = ROOT / ('gradlew.bat' if os.name == 'nt' else 'gradlew')
                with (out / 'prepare.log').open('w') as log:
                    result = subprocess.run([str(wrapper), 'exportGravityLaunch', '--init-script', str(init),
                                             '--console=plain', '--max-workers=2'], cwd=ROOT,
                                            stdout=log, stderr=subprocess.STDOUT)
                check('pinned client launch prepared', result.returncode == 0)
            launch = json.loads((ROOT / 'build/gravity-launch.json').read_text())
            sources = []
            for name in ('GravityF5Witness', 'GravityAvatarProbe'):
                source = temp / (name + '.java')
                source.write_bytes((ROOT / 'verification/gravity-f5' / (name + '.java.txt')).read_bytes())
                sources.append(source)
            compile_args = temp / 'compile.args'
            compile_args.write_text('\n'.join(map(quote, ['-proc:none', '-encoding', 'UTF-8', '-cp',
                                    launch['classpath'], '-d', classes, *sources])), encoding='utf-8')
            compiled = subprocess.run([str(java.with_name('javac.exe' if os.name == 'nt' else 'javac')),
                                       '@' + str(compile_args)], capture_output=True, text=True, cwd=ROOT)
            (out / 'compile.log').write_text(compiled.stdout + compiled.stderr, encoding='utf-8')
            check('temporary witness compiles', compiled.returncode == 0)
            backup = metadata.read_bytes()
            mod = json.loads(backup)
            mod['entrypoints']['client'].append(PACKAGE + 'GravityF5Witness')
            mod['mixins'].append({'config': 'gravity-f5-probe.mixins.json', 'environment': 'client'})
            metadata.write_text(json.dumps(mod), encoding='utf-8')
            (resources / 'gravity-f5-probe.mixins.json').write_text(json.dumps({
                'required': True, 'package': PACKAGE + 'f5probe', 'compatibilityLevel': 'JAVA_17',
                'client': ['GravityAvatarProbe'], 'injectors': {'defaultRequire': 1}}), encoding='utf-8')
            (out / 'options.txt').write_text('onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\n'
                                           'renderDistance:8\nmaxFps:30\nbobView:false\n', encoding='utf-8')
            tokens = ['-Xmx6G', *[arg for arg in launch['jvmArgs'] if not arg.startswith('@')],
                      '-Dvoidcraft.devCommands=true', '-Dvoidcraft.f5.physicalOnly=' + str(args.physical_only).lower(),
                      '-cp', launch['classpath'], launch['mainClass'],
                      '--gameDir', out, '--username', 'GravityWitness', '--width', '1280', '--height', '720']
            arguments = out / 'launch.args'
            arguments.write_text('\n'.join(map(quote, tokens)), encoding='utf-8')
            (ROOT / 'run').mkdir(exist_ok=True)
            (out / 'commit.txt').write_text(subprocess.check_output(['git', 'rev-parse', 'HEAD'],
                                          cwd=ROOT, text=True), encoding='utf-8')
            with (out / 'client.log').open('w', encoding='utf-8') as log:
                process = subprocess.Popen([str(java), '@' + str(arguments)], cwd=ROOT / 'run',
                                           stdout=log, stderr=subprocess.STDOUT,
                                           creationflags=0x08000000 if os.name == 'nt' else 0)
                deadline = time.monotonic() + args.timeout
                progress = time.monotonic()
                while process.poll() is None and time.monotonic() < deadline:
                    time.sleep(1)
                    if time.monotonic() - progress > 35:
                        lines = [line for line in (out / 'client.log').read_text(errors='replace').splitlines()
                                 if 'F5WITNESS' in line]
                        print(lines[-1][-220:] if lines else 'Minecraft starting', flush=True)
                        progress = time.monotonic()
            contents = (out / 'client.log').read_text(errors='replace')
            (out / 'witness.txt').write_text('\n'.join(line for line in contents.splitlines()
                                          if 'F5WITNESS' in line) + '\n', encoding='utf-8')
            check('client exits cleanly', process.poll() == 0)
            check('no renderer or witness failure', 'F5WITNESS FAIL' not in contents
                  and 'Mixin apply failed' not in contents and not list((out / 'crash-reports').glob('*.txt')))
            for phase in range(36 if args.physical_only else 0, 39):
                check('rendered phase ' + str(phase), 'F5WITNESS PASS phase=' + str(phase) + ' ' in contents)
                picture = out / 'screenshots' / ('f5-' + str(phase) + '.png')
                check('actual framebuffer ' + str(phase), picture.exists() and picture.stat().st_size > 1000)
            check('matrix completed', 'F5WITNESS DONE' in contents)
    except Exception as failure:
        report.append('FAIL ' + str(failure))
        print(report[-1], flush=True)
    finally:
        if process is not None and process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=20)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
        if backup is not None:
            metadata.write_bytes(backup)
        (resources / 'gravity-f5-probe.mixins.json').unlink(missing_ok=True)
        for pattern in ('GravityF5Witness*.class', 'GravityAvatarProbe*.class'):
            for path in package.rglob(pattern):
                path.unlink()
        (out / 'report.txt').write_text('\n'.join(report) + '\n', encoding='utf-8')
    return int(any(line.startswith('FAIL ') for line in report))


if __name__ == '__main__':
    raise SystemExit(main())
