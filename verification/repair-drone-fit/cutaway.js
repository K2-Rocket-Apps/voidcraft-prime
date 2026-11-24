// The near quadrant of the blueprinted hull is omitted to expose the installed cradle and lift.
const previous = Canvas.scene.getObjectByName('capture_hull');
if (previous) {
  previous.removeFromParent();
  previous.traverse(mesh => {
    mesh.geometry?.dispose(); mesh.material?.map?.dispose(); mesh.material?.dispose();
  });
}
const hull = new THREE.Group();
hull.name = 'capture_hull';
for (const [type, positions] of Object.entries(params.blocks)) {
  let texture;
  if (params.images[type]) {
    const img = new Image(); img.src = params.images[type]; await img.decode();
    texture = new THREE.Texture(img);
    texture.magFilter = THREE.NearestFilter;
    texture.minFilter = THREE.NearestMipmapLinearFilter;
    texture.colorSpace = THREE.SRGBColorSpace; texture.needsUpdate = true;
  }
  const material = new THREE.MeshLambertMaterial({color: texture ? 0xc5cbd0 : 0x707a80, map:texture || null});
  const mesh = new THREE.InstancedMesh(new THREE.BoxGeometry(16,16,16),material,positions.length);
  const transform = new THREE.Matrix4();
  positions.forEach(([x,y,z],i)=>mesh.setMatrixAt(i,transform.makeTranslation(x,y,z)));
  hull.add(mesh);
}
Canvas.scene.add(hull);
return hull.children.length;
