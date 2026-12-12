// Blockbench author's preview. The carrier is attached to the platform throughout lift travel.
// The exit path above the open hatch is illustrative. Gameplay and permissions need a server/client recording.
const ship = params.ship, grade = params.grade, bay = ship !== 'drone';
const named = n => Animation.all.find(a => a.name === 'animation.' + Project.name + '.' + n);
Modes.options.animate.select();
const setPose = (name,time) => {
  const a = named(name);
  if (Animation.selected !== a) a.select();
  for (const v of Animation.all) v.playing = v === a || (bay && v === named('fit_' + grade));
  Timeline.setTime(Math.min(time,a.length)); Animator.preview(); Canvas.scene.updateMatrixWorld(true);
};
const heavy = ship === 'bastion';
const high = heavy ? 120 : 75;
const along = heavy ? 301 : 165;
const pos = bay ? [along*.74, high+along*(ship === 'strake' ? .55 : .29),-along*1.08] :
  ({light:[27,19,-32],standard:[39,25,-46],capital:[74,41,-90]})[grade];
const target = bay ? [0,high,0] : [0,({light:7,standard:8,capital:15})[grade],0];
const plate = bay && Cube.all.find(c => c.name === (heavy?'lift_plate':'platform_plate'));
const yOffset={light:-2.1,standard:-2.4,capital:-3.05}[grade];
const sequence = bay ? [
  ['closed_idle',0.7], ['power_up',named('power_up').length], ['unlock',named('unlock').length],
  ['open',named('open').length], ['cradle_raise',named('cradle_raise').length],
  ['cradle_release',named('cradle_release').length], ['egress',2], ['hold',0.8], ['ingress',2],
  ['cradle_capture',named('cradle_capture').length], ['clamp',named('clamp').length],
  ['close',named('close').length], ['closed_idle',0.8]
] : [];
const viewport = Preview.selected, width=848,height=512;
const sample = (mode,time) => {
  let state=mode,t=time,exit=0,actorState,actorFraction;
  if(bay){
    for(const [name,duration] of sequence){state=name;if(t<=duration+1e-6) break;t-=duration;}
    if (state === 'power_up') { actorState='startup'; actorFraction=t/named(state).length; }
    else if (['unlock','open','cradle_raise','cradle_release'].includes(state)) { actorState='startup';actorFraction=1; }
    else if (state==='egress') {
      actorState='launch';
      actorFraction=grade==='capital' && ship==='endeavour' ? Math.max(0,(t/2-.7)/.3) : t/2;
    }
    else if (state==='hold') { actorState='flight_hover';actorFraction=t/.8; }
    else if (state==='ingress') {
      actorState='dock_approach';
      actorFraction=grade==='capital' && ship==='endeavour' ? Math.min(1,t/.6) : t/2;
    }
    else if (state==='cradle_capture') { actorState='dock_clamp';actorFraction=t/named(state).length; }
    else if (state==='clamp') { actorState='dock_clamp';actorFraction=1; }
    else if (state==='close') { actorState='shutdown';actorFraction=Math.min(1,t/2); }
    else { actorState='docked_idle';actorFraction=0; }
    window.dockOccupant.userData.pose?.(actorState,actorFraction);
    if(['egress','ingress','hold'].includes(state)){
      const u=state==='hold'?1:Math.min(1,Math.max(0,state==='egress'?t/2:1-t/2));
      exit=u*u*(3-2*u)*(heavy?76:61);state='approach_lights';
    }
  }
  if (!bay && mode==='shutdown') {
    for (const stage of ['dock_approach','dock_clamp','shutdown']) {
      state=stage;
      if (t<=named(stage).length) break;
      t-=named(stage).length;
    }
  }
  setPose(state,t);
  if(bay){
    const bb=new THREE.Box3().setFromObject(plate.mesh),at=bb.getCenter(new THREE.Vector3());
    window.dockOccupant.position.set(at.x,bb.max.y+yOffset+exit,at.z+(grade==='capital'?2.25:0));
  }
  return state;
};
const capture = (mode,time) => {
  sample(mode,time);
  VD.hideHelpers();VD.cam(pos,target,bay?36:34);
  Canvas.scene.background=new THREE.Color(0x232b35);
  viewport.camera.aspect=width/height;viewport.camera.updateProjectionMatrix();viewport.renderer.setSize(width,height,false);
  viewport.render();
  return viewport.canvas.toDataURL('image/jpeg',0.92).split(',')[1];
};
window.droneCapture={frame:capture,sample};
return bay ? [['cycle',sequence.reduce((a,p)=>a+p[1],0)]] :
  [['startup',named('startup').length],['shutdown',['dock_approach','dock_clamp','shutdown'].reduce((n,s)=>n+named(s).length,0)]];
