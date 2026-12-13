import fs from 'node:fs';
import path from 'node:path';
import {gzipSync} from 'node:zlib';
import {createRequire} from 'node:module';
import {clips} from './reel.mjs';
import {createPlayer} from './playback.mjs';

function read(dir,name) {
    return fs.readFileSync(path.join(dir,name),'utf8');
}

const theme=`
:root {
    color-scheme:light dark;
    --foreground:light-dark(#142336,#e9f0fa);
    --background:light-dark(#f6f9fc,#0c1320);
    --muted-foreground:light-dark(#52677f,#9bacc1);
    --secondary:light-dark(#e6edf4,#223249);
    --accent:light-dark(#c8f2e9,#143d42);
    --accent-foreground:light-dark(#125c53,#8ff3e2);
    --border:light-dark(#d2dfe9,#26354a);
    --ring:light-dark(#097d6d,#4de7c8);
    --radius:14px;
    --font-sans:system-ui,sans-serif;
    --font-mono:ui-monospace,monospace;
}
body{background:var(--background);padding:clamp(12px,2vw,26px)}
@media(min-width:626px){main{grid-template-columns:minmax(0,1fr) minmax(240px,32%);max-width:clamp(596px,calc(115vh - 100px),940px);gap:22px}}
`;

export async function offline(page,here,work,deps,glb) {
    const directory=path.dirname(glb);
    const shaders=path.join(here,'../../android/app/src/main/assets/stretch_3d/studio');
    const sources=Object.fromEntries(fs.readdirSync(shaders).map(k=>[k,read(shaders,k)]));
    await page.evaluate(createPlayer,{sources,width:864,height:984});
    const poster=await page.evaluate(async ([key,,yaw,pitch,shirt])=>{
        const period=await window.player.select(key,shirt);
        window.player.paint({ms:period*.49,yaw,pitch,highlight:false});
        return window.player.canvas.toDataURL('image/jpeg',.95);
    },clips[0]);
    const require=createRequire(path.join(deps,'package.json'));
    const bundle=await require('esbuild').build({
        entryPoints:[path.join(here,'viewer.mjs')],nodePaths:[path.join(deps,'node_modules')],
        write:false,minify:true,bundle:true,format:'iife',platform:'browser',target:'es2022',
    });
    const images={};
    for(const group of ['kits','glow','shade','light']) {
        for(const file of fs.readdirSync(path.join(directory,group)).sort()) {
            if(!file.endsWith('.png')) continue;
            images[group+'_'+file.slice(0,-4)]=fs.readFileSync(path.join(directory,group,file),'base64');
        }
    }
    const model=gzipSync(fs.readFileSync(glb),{level:9}).toString('base64');
    const licenses=read(here,'rocketbox/LICENSE.md')+'\n'+read(deps,'node_modules/three/LICENSE');
    const source=read(here,'viewer.html')
        .replace('POSTER_URL',()=>poster)
        .replace('VIEWER_DATA',()=>JSON.stringify({model,images,sources,clips}).replaceAll('<','\\u003c'))
        .replace('VIEWER_SCRIPT',()=>bundle.outputFiles[0].text.replace(/<\/script/gi,'<\\/script'))
        .replace('</body>',()=>'<!--\n'+licenses+'\n-->\n</body>');
    fs.mkdirSync(work,{recursive:true});
    fs.writeFileSync(path.join(work,'viewer.html'),source.replace('<style>','<style>'+theme));
    fs.writeFileSync(path.join(work,'inline.html'),source);
    console.log('Offline viewer',source.length,'characters',Object.keys(images).length,'textures');
}
