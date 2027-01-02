"""Save the yard as .blend files you can scrub through: every moving part keyed from the same pose as the film.

`shipyard.blend` has no ship in it, because her blocks use Minecraft's own textures, which must not be shared.
`shipyard-with-ship.blend` has her, for this computer only. Sparks, weld light and the hologram's sweep are worked out
frame by frame in show.py, so they are not in either file.

    blender -b --factory-startup -P save_blend.py -- <ship stem> <plan.json> <folder to commit> <local folder>
"""
import sys
from pathlib import Path

import bpy
import numpy as np

sys.path.insert(0, str(Path(__file__).parent))
import kit  # noqa: E402
import show as film  # noqa: E402
import timeline as tl  # noqa: E402

STEP = 4
MOVING = ('bridge_', 'arm_', 'small_arm_', 'mast_', 'cradle_', 'carrier', 'conveyor_', 'bay_door_', 'chamber_door_', 'side_door', 'piece_', 'beam_', 'flame_')
SHOWN = ('piece_', 'beam_', 'flame_')


def key(thing, path, frames, values):
    """Key only where a value changes, so a part that stands still costs two keys."""
    values = np.asarray(values, float).reshape(len(frames), -1)
    if path == 'rotation_quaternion':
        for i in range(1, len(values)):
            if values[i] @ values[i - 1] < 0:
                values[i] *= -1
    moves = np.abs(np.diff(values, axis=0)).max(1) > 1e-5
    if not moves.any():
        return 0
    use = np.concatenate([[True], moves]) | np.concatenate([moves, [True]])
    for frame, value in zip(np.asarray(frames)[use], values[use]):
        setattr(thing, path, bool(value[0]) if path.startswith('hide') else (value.tolist() if len(value) > 1 else float(value[0])))
        thing.keyframe_insert(path, frame=int(frame))
    return int(use.sum())


def main():
    stem, plan, shared, local = sys.argv[sys.argv.index('--') + 1:][:4]
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = kit.preview(1920, 1080, 8, tl.FILM_FPS)
    bpy.context.preferences.edit.keyframe_new_interpolation_type = 'LINEAR'
    show = film.Show(stem, plan)
    total = round(tl.TOTAL * tl.FILM_FPS)
    scene.frame_start, scene.frame_end = 0, total - 1
    frames = [*range(0, total, STEP), total - 1]
    things = [o for o in bpy.data.objects if o.name.startswith(MOVING)] + [show.root]
    rows = {o: {'location': [], 'rotation_quaternion': [], 'scale': [], 'hide_viewport': []} for o in things}
    show.root.rotation_mode = 'XYZ'
    for n in frames:
        show.pose(n / tl.FILM_FPS)
        for o, r in rows.items():
            r['location'].append(tuple(o.location))
            r['scale'].append(tuple(o.scale))
            r['rotation_quaternion'].append(tuple(o.rotation_quaternion if o.rotation_mode == 'QUATERNION' else o.rotation_euler.to_quaternion()))
            r['hide_viewport'].append(o.hide_render)
    eye = {'location': [], 'rotation': [], 'lens': []}
    for n in range(total):
        show.shoot(n / tl.FILM_FPS)
        eye['location'].append(tuple(show.camera.location))
        spin = show.camera.rotation_quaternion if show.camera.rotation_mode == 'QUATERNION' else show.camera.rotation_euler.to_quaternion()
        eye['rotation'].append(tuple(spin))
        eye['lens'].append(show.camera.data.lens)
    count = 0
    for o, r in rows.items():
        o.rotation_mode = 'QUATERNION'
        for path, values in r.items():
            if path == 'hide_viewport':
                if o.name.startswith(SHOWN):
                    count += key(o, path, frames, values) + key(o, 'hide_render', frames, values)
            else:
                count += key(o, path, frames, values)
    show.camera.rotation_mode = 'QUATERNION'
    count += key(show.camera, 'location', range(total), eye['location']) + key(show.camera, 'rotation_quaternion', range(total), eye['rotation'])
    count += key(show.camera.data, 'lens', range(total), eye['lens'])
    for name, step in ((k, tl.START[k]) for k in tl.KEYS):
        scene.timeline_markers.new(name, frame=round(step * tl.FILM_FPS))
    for o in bpy.data.objects:
        if not o.name.startswith(SHOWN):
            o.hide_render = False
    for o in (show.sparks, show.bubble, *show.arcs):
        bpy.data.objects.remove(o)
    scene.frame_set(round((tl.START['plates'] + 18) * tl.FILM_FPS))
    for folder in (shared, local):
        Path(folder).mkdir(parents=True, exist_ok=True)
    bpy.ops.file.pack_all()
    bpy.ops.wm.save_as_mainfile(filepath=str(Path(local) / 'shipyard-with-ship.blend'), compress=True)
    for o in [o for o in bpy.data.objects if o.name.startswith('piece_')]:
        for child in list(o.children):
            bpy.data.objects.remove(child)
        bpy.data.objects.remove(o)
    for material in [m for m in bpy.data.materials if m.name.startswith('ship_')]:
        bpy.data.materials.remove(material)
    for image in list(bpy.data.images):
        bpy.data.images.remove(image)
    bpy.ops.outliner.orphans_purge(do_local_ids=True, do_linked_ids=True, do_recursive=True)
    assert not bpy.data.images, [i.name for i in bpy.data.images]
    bpy.ops.wm.save_as_mainfile(filepath=str(Path(shared) / 'shipyard.blend'), compress=True)
    print(f'{count} keys on {len(things)} parts; sizes', [f'{p.stat().st_size / 1e6:.1f} MB' for p in (Path(local) / 'shipyard-with-ship.blend', Path(shared) / 'shipyard.blend')])


if __name__ == '__main__':
    main()
