// Snapshot the actual animated authoring meshes before switching Blockbench to the bay project.
VD.pose('animation.' + Project.name + '.docked_idle', 0);
Canvas.scene.updateMatrixWorld(true);
const occupant = window.dockOccupant = new THREE.Group();
occupant.name = 'occupied_capture_drone';
const parts = Cube.all.slice();
for (const cube of parts) {
  const mesh = cube.mesh.clone(false);
  mesh.name = cube.name;
  mesh.matrix.copy(cube.mesh.matrixWorld);
  mesh.matrixAutoUpdate = false;
  occupant.add(mesh);
}
const poses = new Map();
const states = params.stills_only ? ['docked_idle'] : ['docked_idle','startup','launch','flight_hover','dock_approach','dock_clamp','shutdown'];
for (const name of states) {
  const action = Animation.all.find(a => a.name.endsWith('.' + name));
  const count = name === 'docked_idle' ? 1 : Math.ceil(action.length*30)+1;
  const stride = parts.length*16;
  const matrices = new Float32Array(count*stride);
  for(let frame=0;frame<count;frame++) {
    VD.pose(action.name,Math.min(frame/30,action.length));
    Canvas.scene.updateMatrixWorld(true);
    for(let i=0;i<parts.length;i++) parts[i].mesh.matrixWorld.toArray(matrices,frame*stride+i*16);
  }
  poses.set(name,{count,stride,matrices});
}
occupant.userData.pose = (name, ratio) => {
  const {count,stride,matrices} = poses.get(name);
  const offset = Math.max(0,Math.min(count-1,Math.round(ratio*(count-1))))*stride;
  occupant.children.forEach((mesh,index) => {
    mesh.matrix.fromArray(matrices,offset+16*index);
    mesh.matrixWorldNeedsUpdate=true;
  });
};
return occupant.children.length;
