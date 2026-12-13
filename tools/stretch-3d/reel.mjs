import fs from 'node:fs';
import path from 'node:path';
import {spawn} from 'node:child_process';
import {once} from 'node:events';
import {createPlayer} from './playback.mjs';

export const clips=[
    ['hipflexor','Hip flexor stretch',-44,12,'lagoon'],
    ['wgs',"World’s greatest stretch",56,14,'ember'],
    ['needle','Thread the needle',-44,18,'iris'],
    ['ninety','90/90 stretch',-25,32,'lagoon'],
    ['catcow','Cat–Cow',79,10,'ember'],
    ['fold','Hamstring stretch',118,12,'iris'],
    ['elephant','Elephant walks',126,14,'lagoon'],
    ['plow','Plow pose',76,10,'ember'],
    ['shoulderir','Shoulder internal rotation',148,9,'iris'],
];

function setupTitles() {
    const {canvas}=window.player;
    const out=document.createElement('canvas');
    const w=canvas.width,h=canvas.height;
    out.width=w;out.height=h;
    const g=out.getContext('2d',{alpha:false});
    const u=w/960;
    function line(x,y,x2,r,color) {
        g.beginPath();
        g.moveTo(x,y);
        g.lineTo(x2,y);
        g.strokeStyle=color;
        g.lineWidth=r;
        g.lineCap='round';
        g.stroke();
    }
    window.sceneFrame = ({index,title,ms,ratio,turn,tilt,scale,fade,still,orbit})=>{
        window.player.paint({ms,yaw:turn,pitch:tilt,zoom:scale,hold:orbit,highlight:false});
        g.drawImage(canvas,0,0);
        g.save();
        g.scale(u,u);
        const base=h/u;
        g.textBaseline='middle';
        g.fillStyle='#60efd7';
        g.font='600 25px -apple-system, BlinkMacSystemFont, Arial, sans-serif';
        g.fillText(String(index+1).padStart(2,'0'),49,64);
        g.fillStyle='#8396b2';
        g.fillText('/ 09',87,64);
        g.fillStyle='#f7f9ff';
        g.font='bold 34px -apple-system, BlinkMacSystemFont, Arial, sans-serif';
        g.fillText(title,171,64);
        if(!still) {
            line(52,base-45,908,5,'#29374b');
            line(52,base-45,52+856*ratio,5,'#59ead0');
        }
        if(fade>0) {
            g.fillStyle='rgba(13,21,35,'+fade+')';
            g.fillRect(0,0,960,base);
        }
        g.restore();
        return out.toDataURL(still?'image/png':'image/jpeg',.973).split(',')[1];
    };
}

export async function showcase(page,kind,here,work,guard) {
    const width=Number(process.env.WIDTH||1080);
    const height=Number(process.env.HEIGHT||1350);
    const fps=Number(process.env.FPS||60);
    const selected=process.argv[3]?.split(',');
    const shaders=path.join(here,'../../android/app/src/main/assets/stretch_3d/studio');
    const sources=Object.fromEntries(fs.readdirSync(shaders).map(k=>[k,fs.readFileSync(path.join(shaders,k),'utf8')]));
    await page.evaluate(createPlayer,{sources,width,height});
    await page.evaluate(setupTitles);
    const still=kind==='stills';
    const orbit=kind==='orbit';
    const folder=path.join(work,'stills');
    const target=process.env.VIDEO||path.join(work,orbit?'orbit.mp4':'stretches.mp4');
    if(still)fs.mkdirSync(folder,{recursive:true});
    const enc=still?null:spawn('ffmpeg',['-loglevel','error','-y','-f','image2pipe','-framerate',String(fps),
        '-i','-','-c:v','libx264','-crf','16','-preset','medium','-threads','4','-pix_fmt','yuv420p',
        '-movflags','+faststart',target],{stdio:['pipe','ignore','inherit']});
    const done=enc && once(enc,'close');
    try {
        for(const [index,[key,title,yaw,pitch,kit]] of clips.entries()) {
            if(selected&&!selected.includes(key))continue;
            const period=await page.evaluate(([k,c])=>window.player.select(k,c),[key,kit]);
            const loops=key==='elephant'?2:1;
            const length=orbit?12000:period*loops;
            const count=still?1:Math.round(length*fps/1000);
            for(let i=0;i<count;i++) {
                if(i%fps===0)guard();
                const ratio=still ? .53 : i/count;
                const ms=ratio*length;
                const phase=ratio*2*Math.PI;
                const turn=orbit ? yaw+360*(ratio-.064*Math.sin(phase)) : yaw-(still?0:Math.cos(phase/2)*7.5);
                const tilt=orbit ? 15+7*Math.sin(phase)+.48*(pitch-12) : pitch+(still?0:1.5*Math.sin(phase/2));
                const scale=orbit ? .96 : still?1:1.01-.02*Math.cos(phase);
                const fade=still || (index===0 && ms<195) ? 0 : Math.max(0,1-Math.min(ms,length-ms)/195);
                const data=await page.evaluate(settings=>window.sceneFrame(settings),
                    {index,title,ms,ratio,turn,tilt,scale,fade,still,orbit});
                const pixels=Buffer.from(data,'base64');
                if(still)fs.writeFileSync(path.join(folder,key+'.png'),pixels);
                else if(!enc.stdin.write(pixels))await once(enc.stdin,'drain');
            }
            console.log(key, count, 'frames');
        }
    } finally {
        if(enc) {
            enc.stdin.end();
            const [status]=await done;
            if(status!==0)throw Error('Video export failed');
        }
    }
}
