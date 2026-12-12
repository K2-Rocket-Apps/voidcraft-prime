// params: repo, kind, texName — writes the current project's texture + glowmask under textures/<kind>/<texName>
const res = params.repo + '/modules/voidcraft-client/src/main/resources/assets/voidcraft';
const tex = Texture.all[0];
Blockbench.writeFile(res + '/textures/' + params.kind + '/' + params.texName + '.png', { content: tex.getDataURL(), savetype: 'image' });
Blockbench.writeFile(res + '/textures/' + params.kind + '/' + params.texName + '_glowmask.png', { content: VD.glowURL, savetype: 'image' });
return { w: tex.width, h: tex.height };
