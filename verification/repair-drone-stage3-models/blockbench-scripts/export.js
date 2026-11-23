// params: id, repo, tmp
const id = params.id, kind = params.kind || 'entity', res = params.repo + '/modules/voidcraft-client/src/main/resources/assets/voidcraft';
Modes.options.edit.select(); Timeline.setTime(0); Canvas.updateAll();
Project.name = id; Project.model_identifier = id; Project.geometry_name = id;
const tex = Texture.all[0]; tex.name = id + '.png';
const out = {};
const art = params.repo + '/art/blockbench/' + id + '/' + id + '.bbmodel';
Blockbench.writeFile(art, { content: Codecs.project.compile(), savetype: 'text' }); out.bbmodel = art;
Blockbench.writeFile(res + '/textures/' + kind + '/' + (params.texName || id) + '.png', { content: tex.getDataURL(), savetype: 'image' });
Blockbench.writeFile(res + '/textures/' + kind + '/' + (params.texName || id) + '_glowmask.png', { content: VD.glowURL, savetype: 'image' });
const built = Animator.buildFile(undefined, false);
Blockbench.writeFile(params.tmp + '/' + id + '.animation.json', { content: typeof built === 'string' ? built : JSON.stringify(built, null, 2), savetype: 'text' });
let geo = Codecs.bedrock.compile();
Blockbench.writeFile(params.tmp + '/' + id + '.geo.json', { content: typeof geo === 'string' ? geo : JSON.stringify(geo, null, 2), savetype: 'text' });
out.cubes = Cube.all.length; out.bones = Group.all.length; out.anims = Animation.all.length; out.codec = Format.codec.id;
return out;
