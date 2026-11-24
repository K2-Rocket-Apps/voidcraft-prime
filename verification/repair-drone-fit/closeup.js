// Peer through the open side of the installed bay, at skid height, with the actual fitted clamp pose.
const sample=window.droneCapture.sample;
const plate=Cube.all.find(c=>c.name===(params.ship==='bastion'?'lift_plate':'platform_plate'));
sample('cycle',0);
Canvas.scene.updateMatrixWorld(true);
const bounds=new THREE.Box3().setFromObject(plate.mesh);
const at=bounds.getCenter(new THREE.Vector3());
const heavy=params.grade==='capital';
const height=heavy?14:8, distance=heavy?78:49;
VD.hideHelpers();
// View the Bastion cradle between its corner rails.
const side = params.ship === 'bastion' ? 0.13 : 0.8;
const rise = params.ship === 'bastion' ? 0.38 : 0.30;
VD.cam([at.x+distance*side,at.y+height+distance*rise,at.z-distance], [at.x,at.y+height,at.z], 34);
const v=Preview.selected;
Canvas.scene.background=new THREE.Color(0x232b35);
v.camera.aspect=1.5;v.camera.updateProjectionMatrix();v.renderer.setSize(960,640,false);
VD.shot(params.output);
if(params.door){
  Canvas.scene.getObjectByName('capture_hull')?.removeFromParent();
  window.dockOccupant?.removeFromParent();
  VD.pose('animation.'+Project.name+'.open',namedLength());
  VD.cam([111,135,-153],[0,69,0],35);v.camera.aspect=1.65;v.camera.updateProjectionMatrix();
  v.renderer.setSize(990,600,false);Canvas.scene.background=null;
  VD.shot(params.door);
}
return true;
function namedLength(){return Animation.all.find(a=>a.name.endsWith('.open')).length;}
