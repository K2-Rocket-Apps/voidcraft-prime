"""Run sequentially to keep the Loom groups stable and limit raw storage."""
import subprocess,sys,shutil,os
from pathlib import Path

root = Path(__file__).resolve().parents[2]
build = root / 'build'
ffmpeg = sys.argv[1]
modes = sys.argv[2:] or ['range','eva','endeavour']
failed = []
for mode in modes:
    assert mode in ('range','course','warp','reverse','eva','endeavour','endeavour5','beam','nullstar','array','spinal','flak','launcher','transport','turn')
    compact=os.environ.get("PS01_COMPACT")=="1"
    minimum=(570_000_000 if mode in ("range","reverse") else 380_000_000) if compact else (
        3_200_000_000 if mode in ('range','reverse') else 2_200_000_000)
    if shutil.disk_usage(build).free < minimum:
        raise OSError('Insufficient raw capture space')
    cmd = [sys.executable,'verification/ps01/capture.py']
    if mode!='range': cmd.append('--'+mode)
    print('Starting',mode,flush=True)
    run = subprocess.run(cmd,cwd=root)
    folder = Path((build/'psrun.txt').read_text()).resolve()
    assert folder.parent==build.resolve() and folder.name.startswith('pslive-')
    if run.returncode:
        failed.append(mode)
        print('Evidence incomplete',mode,folder,flush=True)
        continue
    subprocess.run([sys.executable,'verification/ps01/film.py',ffmpeg,mode],cwd=root,check=True)
    # film.py has decoded both outputs to completion. Only discard this run's own raw scratch buffers.
    for view in ('client','observer'):
        path = folder/view/('capture.jpgs' if compact else 'capture.zrgb')
        assert path.resolve().parent == folder/view
        path.unlink()
    print('Encoded',mode,folder,flush=True)
if failed: raise RuntimeError(failed)
