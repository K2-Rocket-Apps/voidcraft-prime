"""Measure actual oriented cube corners for the navigation envelope in the editable Blockbench models."""

import json
from capture import evidence, js, openmod

measurements = {}
for grade, origin in [("light", 0.34), ("standard", 0.45), ("capital", 0.85)]:
    openmod("repair_drone_" + grade)
    measurements[grade] = js(
        """
        const corners = Cube.all.filter(c => !c.parent.name.endsWith('_flame')).map(c => {
            const geom=c.mesh.geometry; if(!geom.boundingBox)geom.computeBoundingBox();
            const verts=[];
            for(const x of [geom.boundingBox.min.x,geom.boundingBox.max.x])
              for(const y of [geom.boundingBox.min.y,geom.boundingBox.max.y])
                for(const z of [geom.boundingBox.min.z,geom.boundingBox.max.z])
                  verts.push(new THREE.Vector3(x,y,z));
            return [c,verts];
        });
        const out={}, v=new THREE.Vector3();
        for(const state of ['docked_idle','startup','launch','flight_hover','flight_forward','dock_approach',
                            'emergency_recall','damaged_limp','tool_deploy','inspect_scan','weld_repair',
                            'component_repair','tool_retract']){
            const a=Animation.all.find(a=>a.name.endsWith('.'+state));let radius=0,low=Infinity,high=-Infinity;
            for(let k=0;k<=Math.ceil(a.length*30);k++){
                VD.pose(a.name,Math.min(k/30,a.length));Canvas.scene.updateMatrixWorld(true);
                for(const [c,verts] of corners)for(const vert of verts){
                    v.copy(vert).applyMatrix4(c.mesh.matrixWorld);
                    radius=Math.max(radius,Math.hypot(v.x,v.z)/16);
                    low=Math.min(low,v.y/16-params.origin);high=Math.max(high,v.y/16-params.origin);
                }
            }
            out[state]={horizontalRadius:+radius.toFixed(4),minY:+low.toFixed(4),maxY:+high.toFixed(4)};
        }
        return out;
    """,
        origin=origin,
    )
    print(grade, measurements[grade], flush=True)
(evidence / "blockbench-flight-bounds.json").write_text(
    json.dumps(measurements, indent=2) + "\n"
)
