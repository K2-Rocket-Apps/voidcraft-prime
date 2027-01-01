"""Copy completed Loom runtime outputs into a private launcher. Never modify the build classes."""
import os
from pathlib import Path
import shutil
import tempfile

root=Path(__file__).resolve().parents[2]
checkout=Path(tempfile.mkdtemp(prefix='.ps01-runtime-',dir=root.parent))
for file in ("build/ps.cp",".gradle/loom-cache/launch.cfg"):
    body=(root/file).read_text()
    dst=checkout/file
    dst.parent.mkdir(parents=True,exist_ok=True)
    dst.write_text(body.replace(str(root/'build'),str(checkout/'build')))
for entry in (root/'build/ps.cp').read_text().strip().split(os.pathsep):
    src=Path(entry)
    if not src.is_relative_to(root/'build'): continue
    dst=checkout/src.relative_to(root)
    dst.parent.mkdir(parents=True,exist_ok=True)
    if src.is_dir(): shutil.copytree(src,dst)
    else: shutil.copy2(src,dst)
for src in list((root/'verification/ps01').glob('*.py'))+list((root/'verification/ps01').glob('*.java.txt'))+[
        root/'verification/moving-endeavour/MovingShipStage.java.txt',
        root/'verification/ax07/BackgroundWindow.java.txt']:
    dst=checkout/src.relative_to(root)
    dst.parent.mkdir(parents=True,exist_ok=True)
    shutil.copy2(src,dst)
(root/'build/ps-snapshot.txt').write_text(str(checkout))
print(checkout)
