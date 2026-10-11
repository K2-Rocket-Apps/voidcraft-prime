"""Genuine pinned Loom server launch with isolated Windows exclusion-bookkeeping compatibility."""
import hashlib
import json
import datetime as dt
from pathlib import Path
import re
import socket
import subprocess
import sys
import uuid

root = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(root / 'scripts'))
import client_evidence


def has_client_class(class_text: str) -> bool:
    return any(prefix in class_text for prefix in (
        'dev.voidcraft.client.', 'dev.voidcraft.adapter.vs.client.',
        'dev.voidcraft.adapter.fabric.client.',
    ))


@client_evidence._serialize_tree_capture
def qualify(*, tree: Path) -> Path:
    root = tree.resolve(strict=True)
    if not __debug__:
        raise RuntimeError('Optimized Python disables qualification assertions; use normal Python')
    if not sys.platform.startswith("win"):
        raise RuntimeError("This compatibility qualification is Windows-only")
    protected = [root / 'gradle.lockfile', root / 'gradle/verification-metadata.xml', root / 'gradle.properties']
    before = {str(path.relative_to(root)): hashlib.sha256(path.read_bytes()).hexdigest() for path in protected}
    token = dt.datetime.now(dt.timezone.utc).strftime('%Y%m%dT%H%M%SZ') + '-' + uuid.uuid4().hex[:8]
    report = root / 'build/reports/runtime/windows-server-compat' / ('capture-' + token)
    report.mkdir(parents=True, exist_ok=False)
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        port = probe.getsockname()[1]
    command = client_evidence.build_command(root)
    command[command.index('runClient')] = 'runServer'
    command.extend(['-I', str(Path(__file__).with_name('windows-server-lock-compat.init.gradle'))])
    properties = root / 'run/server.properties'
    old = properties.read_bytes() if properties.exists() else None
    process = None
    try:
        properties.parent.mkdir(parents=True, exist_ok=True)
        properties.write_text(f'level-name=voidcraft-smoke\nlevel-type=minecraft\\:flat\ngenerate-structures=false\n'
                              f'view-distance=4\nsimulation-distance=4\nonline-mode=false\nserver-ip=127.0.0.1\n'
                              f'server-port={port}\nsync-chunk-writes=false\nenable-status=false\n',
                              encoding='utf-8', newline='\n')
        with (report / 'launch.log').open('wb') as log:
            process = subprocess.Popen(command, cwd=root, stdin=subprocess.PIPE, stdout=log,
                                       stderr=subprocess.STDOUT,
                                       **client_evidence._hidden_process_kwargs(sys.platform))
            process.communicate(input=b'stop\n', timeout=600)
        text = (report / 'launch.log').read_text(encoding='utf-8', errors='replace')
        required = ('For help, type "help"', 'Voidcraft Prime baseline initialised on the common entry point',
                    'valkyrienskies 2.4.11', 'Stopping server', 'Saving worlds', 'BUILD SUCCESSFUL')
        for marker in required:
            assert marker in text, f'missing server marker: {marker}'
        assert process.returncode == 0
        assert 'Voidcraft Prime baseline initialised on the client entry point' not in text
        assert not re.search(r'dev[./]voidcraft.*(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)', text)
        for line in text.splitlines():
            if re.search(r'NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError', line):
                assert '[main/WARN] (FabricLoader/Mixin)' in line, line
        assert not re.search(r'Failed to start the minecraft server|A fatal error|Failed to initialize server|'
                             r'Exception in server tick loop|FAILED TO BIND TO PORT|Could not execute entrypoint', text)
        assert re.search(r'Voidcraft space content: .* refused=0', text)
        assert re.search(r'Voidcraft space band: generation=2 .* fits=true', text)
        classes = root / 'run/server-classloading.log'
        class_text = classes.read_text(encoding='utf-8', errors='replace')
        assert not has_client_class(class_text), 'Voidcraft client class loaded on server'
        (report / 'classloading.log').write_bytes(classes.read_bytes())
        after = {str(path.relative_to(root)): hashlib.sha256(path.read_bytes()).hexdigest() for path in protected}
        assert before == after, 'approved dependency state changed'
        (report / 'receipt.json').write_text(json.dumps({'command': command, 'server_port': port,
            'workaround': 'Windows Loom 1.10.5 isolated client exclusion configuration; two already-pinned epoll classifiers',
            'protected_sha256': before, 'dependency_state_unchanged': True,
            'voidcraft_client_classes_loaded': False, 'passed': True}, indent=2) + '\n', encoding='utf-8', newline='\n')
        print('PASS: native Windows dedicated server boot/save/shutdown; no Voidcraft client class loaded; pins unchanged')
    finally:
        if process is not None:
            client_evidence._stop_child(process, sys.platform)
        if old is None:
            properties.unlink(missing_ok=True)
        else:
            properties.write_bytes(old)

    return report


if __name__ == "__main__":
    qualify(tree=root)
