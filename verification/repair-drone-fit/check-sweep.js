// Cell keys use the model's local block grid. Each entry is a set of occupied cells from a complete hull blueprint.
const hulls = Object.entries(params.hulls).map(([id, entries]) => [id,new Set(entries)]);
const failures = {}, bounds = new THREE.Box3();
const drone = window.dockOccupant;
const findings = {};
const obstructions = new Map();
const movingBounds = new Map();
const airframe = new THREE.Box3();
const maxPenetration = (outer, target) => {
  const min = ['x','y','z'].map(a=>Math.min(outer.max[a],target.max[a])-Math.max(outer.min[a],target.min[a]));
  return Math.min(...min);
};
const jaws = Cube.all.filter(c=>/^clamp_(fore|aft)_pad_(left|right)$/.test(c.name));
const rail = side=>drone.children.find(c=>c.name==='skid_rail_'+side);
const jawData = {};
let irisReach = 0;
window.droneCapture.sample('cycle',0); Canvas.scene.updateMatrixWorld(true);
for (const jaw of jaws) {
  const foot = rail(jaw.name.split('_').pop());
  const jawsBox=new THREE.Box3().setFromObject(jaw.mesh), skidBox=new THREE.Box3().setFromObject(foot);
  jawData[jaw.name] = +maxPenetration(jawsBox,skidBox).toFixed(3);
}
const meshes = [...Cube.all.map(c=>[c.name,c.mesh]),...drone.children.map(m=>[m.name,m])];
for(let step=0;step<=Math.ceil(params.duration*20);step++){
  const state=window.droneCapture.sample('cycle',Math.min(params.duration,step/20));
  Canvas.scene.updateMatrixWorld(true);
  movingBounds.clear(); airframe.makeEmpty();
  for(const [name,mesh] of meshes) {
    if(!mesh.geometry.boundingBox) mesh.geometry.computeBoundingBox();
    bounds.copy(mesh.geometry.boundingBox).applyMatrix4(mesh.matrixWorld);
    if (name.startsWith('iris_petal_')) irisReach = Math.max(irisReach,Math.abs(bounds.min.z),Math.abs(bounds.max.z));
    if(mesh.parent === drone) airframe.union(bounds);
    else if (/door_.*_plate$|iris_petal_.*_plate$|^coaming_|^capture_guide_(post|pad)/.test(name))
      movingBounds.set(name,bounds.clone());
    // Probe interiors with a 0.03 model-unit tolerance for numerical noise and seated contact.
    const shift=params.gridOffset;
    const xs=Math.floor((bounds.min.x+shift+0.03)/16),xe=Math.floor((bounds.max.x+shift-0.03)/16);
    const ys=Math.floor((bounds.min.y+0.03)/16),ye=Math.floor((bounds.max.y-0.03)/16);
    const zs=Math.floor((bounds.min.z+shift+0.03)/16),ze=Math.floor((bounds.max.z+shift-0.03)/16);
    for(let x=xs;x<=xe;x++)for(let y=ys;y<=ye;y++)for(let z=zs;z<=ze;z++){
      const key=x+','+y+','+z;
      for(const [hull,blocks] of hulls) if(blocks.has(key)){
        const found=failures[hull]??=new Map();
        if(!found.has(name+key)) found.set(name+key,[name,key,state,step/20]);
      }
    }
  }
  for (const [name,obstacle] of movingBounds) {
    if (maxPenetration(airframe,obstacle)<0.03) continue;
    for (const part of drone.children) {
      const partBounds = new THREE.Box3().setFromObject(part);
      if (maxPenetration(partBounds,obstacle)>0.03 && !obstructions.has(name+part.name))
        obstructions.set(name+part.name,[name,part.name,state,step/20]);
    }
  }
}
for(const [id,list] of hulls)findings[id]=Array.from(failures[id]?.values() || []);
const adjacent = irisReach ? {adjacentIrisGapUnits:+(80-2*irisReach).toFixed(3)} : {};
return {...adjacent,frames:Math.ceil(params.duration*20)+1,clampContact:jawData,droneMechanismIntersections:Array.from(obstructions.values()),hullIntersections:findings};
