import {AnimationClip, AnimationMixer, LoopOnce, Matrix4, PerspectiveCamera, Vector3} from 'three';
import {GLTFLoader} from 'three/addons/loaders/GLTFLoader.js';
import {createPlayer} from './playback.mjs';

const byId=id=>document.getElementById(id);
const data=JSON.parse(byId('assets').textContent);
byId('assets').remove();
const {clips,sources}=data;
const stage=byId('stage'), status=byId('status'), seek=byId('seek');
const reducedMotion=matchMedia('(prefers-reduced-motion: reduce)').matches;
const pose={ms:0,mirror:false,highlight:false,zoom:1,yaw:0,pitch:0};
let active=-1, requested=0, shirt='lagoon', worn, period=0, speed=1;
let playing=!reducedMotion, loading=false, scrubbing=false, last, animation, turn;
const pointers=new Map();
const pressed=(button,on)=>button.setAttribute('aria-pressed',String(on));
const clamp=(x,low,high)=>Math.min(high,Math.max(low,x));
const clock=ms=>(ms/1000).toFixed(1);

function blob(text,type) {
    const bytes=Uint8Array.fromBase64 ? Uint8Array.fromBase64(text) :
        Uint8Array.from(atob(text),c=>c.charCodeAt(0));
    return new Blob([bytes],{type});
}

async function load() {
    const zipped=blob(data.model,'application/gzip');
    delete data.model;
    const stream=zipped.stream().pipeThrough(new DecompressionStream('gzip'));
    const asset=await new GLTFLoader().parseAsync(await new Response(stream).arrayBuffer(),'');
    const mixer=new AnimationMixer(asset.scene);
    const images={};
    for(const [label,content] of Object.entries(data.images)) {
        images['/'+label.replace('_','/')+'.png']=blob(content,'image/png');
    }
    delete data.images;
    let action;
    window.selectClip=key=>{
        mixer.stopAllAction();
        action=mixer.clipAction(AnimationClip.findByName(asset.animations,key));
        action.setLoop(LoopOnce,1);
        action.clampWhenFinished=true;
    };
    window.stretchRig={
        T:{Matrix4,PerspectiveCamera,Vector3},asset,
        man:asset.scene.getObjectByName('Sports_Male_01'),
        mat:asset.scene.getObjectByName('mat'),
        skull:asset.scene.getObjectByName('Bip01_Head'),
        seek(t) {
            action.reset().play();
            mixer.setTime(t);
            asset.scene.updateMatrixWorld(true);
        },
    };
    function connect() {
        createPlayer({sources,images,width:864,height:984});
        const {canvas}=window.player;
        canvas.tabIndex=0;
        stage.append(canvas);
        canvas.addEventListener('webglcontextlost',event=>{
            event.preventDefault();
            cancelAnimationFrame(animation);
            animation=undefined;
            turn=null;
            window.player=undefined;
            loading=true;
            status.textContent='Restoring the 3D view…';
        });
        canvas.addEventListener('webglcontextrestored',()=>{
            canvas.remove();
            loading=false;
            connect();
        });
        canvas.onkeydown=event=>{
            if(event.key===' ') byId('play').click();
            else if(event.key==='ArrowRight') rotate(15,0);
            else if(event.key==='ArrowLeft') rotate(-15,0);
            else if(event.key==='ArrowDown') rotate(0,-10);
            else if(event.key==='ArrowUp') rotate(0,10);
            else return;
            event.preventDefault();
        };
        update(true);
    }
    connect();
}

function home() {
    const [,,yaw,pitch]=clips[requested];
    return {yaw:pose.mirror?-yaw:yaw,pitch,zoom:1};
}

function moveTo(target) {
    const angle=target.yaw-pose.yaw;
    const yaw=pose.yaw+angle-360*Math.round(angle/360);
    turn={from:{...pose},to:{...target,yaw},start:performance.now()};
    requestPaint();
}

function rotate(x,y) {
    turn=null;
    pose.yaw+=x;
    pose.pitch=clamp(pose.pitch+y,-10,89);
    requestPaint();
}

function zoom(factor) {
    turn=null;
    pose.zoom=clamp(pose.zoom*factor,.5,2);
    requestPaint();
}

function requestPaint() {
    if(!animation && !loading && active>=0 && !document.hidden) animation=requestAnimationFrame(paint);
}

function paint(now) {
    animation=undefined;
    if(loading || document.hidden) return;
    if(turn) {
        const t=reducedMotion?1:clamp((now-turn.start)/350,0,1);
        const w=t*t*(3-2*t);
        for(const key of ['yaw','pitch','zoom']) pose[key]=turn.from[key]*(1-w)+turn.to[key]*w;
        if(t>=1) turn=null;
    }
    if(playing && !scrubbing) pose.ms+=clamp(now-(last??now),0,100)*speed;
    last=now;
    window.player.paint(pose);
    const elapsed=pose.ms%period;
    if(!scrubbing) seek.value=elapsed*10000/period;
    byId('time').textContent=clock(elapsed)+' / '+clock(period)+' s';
    if((playing && !scrubbing)||turn) requestPaint();
}

function failed(error) {
    status.textContent='Open the file in a browser with WebGL 2.';
    console.error(error);
}

async function update(rebuild=false) {
    byId('pick').value=requested;
    Array.from(byId('titles').children).forEach((button,i)=>pressed(button,i===requested));
    for(const button of document.querySelectorAll('[data-kit]')) pressed(button,button.dataset.kit===shirt);
    const player=window.player;
    if(loading || !player) return;
    loading=true;
    try {
        while(rebuild || active!==requested || shirt!==worn) {
            const index=requested, kit=shirt;
            if(rebuild || active!==index) {
                if(!rebuild) status.textContent='Loading '+clips[index][1]+'…';
                const duration=await player.select(clips[index][0],kit);
                if(player!==window.player) return;
                rebuild=false;
                period=duration;
                if(active!==index) {
                    turn=null;
                    Object.assign(pose,home());
                    pose.ms=active===-1 || !playing ? period*.49 : 0;
                    active=index;
                }
                player.canvas.setAttribute('aria-label',clips[index][1]+'. Use the arrow keys to rotate.');
                stage.setAttribute('data-stretch',clips[index][0]);
            } else {
                await player.outfit(kit);
                if(player!==window.player) return;
            }
            worn=kit;
        }
        status.textContent='';
        last=undefined;
        loading=false;
        player.paint(pose);
        byId('poster')?.remove();
        requestPaint();
    } catch(error) {
        if(player===window.player) failed(error);
    }
}

function choose(i) {
    requested=(i+clips.length)%clips.length;
    update();
}

function play() {
    byId('play').setAttribute('aria-label',playing?'Pause':'Play');
    byId('play').querySelector('path').setAttribute('d',playing?'M5 4h5v16H5zm9 0h5v16h-5z':'M6 3L21 12 6 21Z');
    last=undefined;
    requestPaint();
}

clips.forEach(([,title],index)=>{
    const button=document.createElement('button');
    const number=document.createElement('small');
    number.textContent=String(index+1).padStart(2,'0');
    button.append(number,title);
    button.onclick=()=>choose(index);
    byId('titles').append(button);
    byId('pick').add(new Option(number.textContent+'   '+title,index));
});
byId('pick').onchange=e=>choose(Number(e.target.value));
byId('next').onclick=()=>choose(requested+1);
byId('previous').onclick=()=>choose(requested-1);
byId('play').onclick=()=>{playing=!playing; play();};
byId('speed').onclick=event=>{
    speed=speed===1 ? .5 : speed===.5 ? .75 : 1;
    event.currentTarget.textContent=speed+'×';
};
byId('mirror').onclick=event=>{
    turn=null;
    pose.mirror=!pose.mirror;
    pose.yaw=-pose.yaw;
    pressed(event.currentTarget,pose.mirror);
    requestPaint();
};
byId('muscles').onclick=event=>{
    pose.highlight=!pose.highlight;
    pressed(event.currentTarget,pose.highlight);
    requestPaint();
};
byId('reset').onclick=()=>moveTo(home());
byId('out').onclick=()=>zoom(1/1.2);
byId('in').onclick=()=>zoom(1.2);
for(const button of document.querySelectorAll('[data-kit]')) button.onclick=()=>{
    shirt=button.dataset.kit;
    update();
};
for(const button of document.querySelectorAll('[data-angle]')) button.onclick=()=>{
    moveTo({yaw:Number(button.dataset.angle),pitch:9,zoom:1});
};
seek.oninput=()=>{
    if(period) pose.ms=period*Math.min(.999999,Number(seek.value)/10000);
    requestPaint();
};
seek.onpointerdown=event=>{scrubbing=true; seek.setPointerCapture(event.pointerId);};
seek.onlostpointercapture=()=>{scrubbing=false; last=undefined; requestPaint();};
function distance() {
    const [a,b]=pointers.values();
    return Math.hypot(a.clientX-b.clientX,a.clientY-b.clientY);
}
stage.onpointerdown=e=>{
    if(e.button!==0) return;
    stage.setPointerCapture(e.pointerId);
    pointers.set(e.pointerId,e);
};
stage.onpointermove=e=>{
    const a=pointers.get(e.pointerId);
    if(!a) return;
    const before=pointers.size===2 && distance();
    pointers.set(e.pointerId,e);
    if(before) zoom(distance()/before);
    if(pointers.size===1) rotate((a.clientX-e.clientX)*205/stage.clientWidth,(e.clientY-a.clientY)*128/stage.clientHeight);
};
stage.onlostpointercapture=e=>pointers.delete(e.pointerId);
stage.addEventListener('wheel',e=>{
    e.preventDefault();
    zoom(Math.exp(-clamp(e.deltaY,-200,200)*.002));
},{passive:false});
document.addEventListener('visibilitychange',()=>{
    cancelAnimationFrame(animation);
    animation=undefined;
    last=undefined;
    requestPaint();
});
play();
update();
load().catch(failed);
