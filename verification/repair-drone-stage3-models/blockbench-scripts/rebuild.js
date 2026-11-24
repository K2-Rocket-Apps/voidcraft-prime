// clear current project geometry/animations before re-running a model script
Animation.all.slice().forEach((a) => a.remove(false));
Outliner.root.slice().forEach((n) => n.remove(false));
Cube.all.slice().forEach((c) => c.remove(false));
return { ok: true };
