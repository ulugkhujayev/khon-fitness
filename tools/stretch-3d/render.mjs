import fs from 'node:fs';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {fileURLToPath} from 'node:url';
import {createRequire} from 'node:module';
import {execFileSync} from 'node:child_process';
import {showcase} from './reel.mjs';
import {offline} from './offline.mjs';
import {testViewer} from './test_viewer.mjs';

const here=path.dirname(fileURLToPath(import.meta.url));
const work=path.resolve(process.env.STRETCH_WORK || path.join(here,'work'));
const deps=path.resolve(process.env.STRETCH_DEPS || work);
const require=createRequire(path.join(deps,'package.json'));
const puppeteer=require('puppeteer-core');
const validator=require('gltf-validator');
const glb=path.resolve(process.env.STRETCH_OUTPUT || path.join(here,'../../android/app/src/main/assets/stretch_3d'),'man.glb');
const round=process.argv[2];
if (!/^(validate|viewer|reel|orbit|stills|S[1-4]|T[1-3]|U[12])$/.test(round||'')) throw Error('Use validate, viewer, reel, orbit, stills or a candidate folder name');
function guard() {
    const result=execFileSync('df',['-m','/'],{encoding:'utf8'}).trim().split('\n').pop().trim().split(/\s+/);
    if (+result[3]<28611) throw Error('Free disk '+result[3]+' MiB is below 28611 MiB');
    return result[3];
}
console.log('df -m / available',guard(),'MiB');
const model=fs.readFileSync(glb);
const digest=createHash('sha256').update(model).digest('hex');
console.log('GLB SHA-256',digest);
const report=await validator.validateBytes(new Uint8Array(model),{maxIssues:50});
const issues=report.issues;
console.log('Khronos',report.validatorVersion,'errors',issues.numErrors,'warnings',issues.numWarnings,'infos',issues.numInfos);
if(issues.numErrors || issues.numWarnings) console.log(issues.messages.filter(i=>i.severity<2).slice(0,12));
if(issues.numErrors) process.exit(1);
if(round==='validate') process.exit(0);
const chrome=process.env.CHROME || (process.platform==='darwin'?'/Applications/Google Chrome.app/Contents/MacOS/Google Chrome':'/usr/bin/google-chrome');
const browser=await puppeteer.launch({executablePath:chrome,pipe:true,headless:true,
    args:['--no-first-run','--disable-background-networking','--disable-extensions',
    '--disable-sync','--disable-component-update','--disable-crash-reporter','--disable-breakpad','--no-default-browser-check']});
try {
    const page=await browser.newPage();
    await page.setViewport({width:720,height:820,deviceScaleFactor:1});
    const three=path.join(deps,'node_modules','three');
    await page.setRequestInterception(true);
    page.on('request',async r=>{
        const url=new URL(r.url());
        if(url.protocol==='blob:' || url.protocol==='data:') return r.continue();
        if(url.hostname!=='studio.invalid') return r.abort();
        const name=url.pathname;
        const file=name==='/'?path.join(here,'studio.html'):name==='/man.glb'?glb:
            name.match(/^\/(glow|shade|light|kits)\/[a-z]+\.png$/)?path.join(path.dirname(glb),name.slice(1)):
            name.startsWith('/three/')?path.join(three,name.slice(7)):null;
        if(!file || !fs.existsSync(file)) return r.respond({status:404});
        return r.respond({contentType:file.endsWith('.js')?'application/javascript':file.endsWith('.html')?'text/html':'application/octet-stream',
            body:file===glb?model:fs.readFileSync(file)});
    });
    page.on('pageerror',e=>console.error(e.message));
    page.on('console',m=>{if(m.type()==='error') console.error(m.text());});
    await page.goto('http://studio.invalid/',{timeout:60000});
    await page.waitForFunction(()=>window.studioReady,{timeout:60000});

    if (round==='viewer') {
        await offline(page,here,work,deps,glb);
        await testViewer(browser,path.join(work,'viewer.html'));
    } else if (round==='reel' || round==='orbit' || round==='stills') {
        await showcase(page,round,here,work,guard);
    } else {
        await renderDiagnostics(page);
    }
} finally {
    await browser.close();
}

async function renderDiagnostics(page) {
    const out=path.join(work,'candidates',round,'frames');
    fs.mkdirSync(out,{recursive:true});
    await page.evaluate(()=>window.setRest());
    for (const [view,yaw] of [['front',0],['back',180],['left',90],['right',270]]) {
        guard();
        const bytes=await page.evaluate(yaw=>window.picture(yaw,0,false,false,1550),yaw);
        fs.writeFileSync(path.join(out,'dress-'+view+'.png'),Buffer.from(bytes,'base64'));
    }
    const keys=process.argv[3] ? [process.argv[3]] : ['hipflexor','wgs','needle','ninety','catcow','fold','elephant','plow','shoulderir'];
    for (const key of process.env.DRESS_ONLY ? [] : keys) {
        await page.evaluate(key=>window.selectClip(key),key);
        for (const frame of [0,15,30]) {
            await page.evaluate(t=>window.setPose(t),frame/60);
            const cameras=[];
            for (let i=0;i<(frame===30?8:4);i++) cameras.push([(328+i*(frame===30?45:90))%360,10,'orbit'+i]);
            if(frame===30) {
                cameras.push([328,55,'orbit8'],[148,55,'orbit9']);
                for(const [name,yaw] of [['front',0],['left',90],['right',270],['back',180],['app',328]]) {
                    cameras.push([yaw,name==='app'?10:0,'head-'+name,true,name!=='app']);
                }
                if(key==='elephant') cameras.push([36,14,'detail-front'],[180,5,'detail-back'],[90,5,'detail-side']);
            }
            for (const [yaw,pitch,name,head=false,local=false] of cameras) {
                if(process.env.FOCUSED && !(frame===30 && (name==='orbit0' || name==='orbit3' || name==='head-front'))) continue;
                guard();
                const bytes=await page.evaluate(args=>window.picture(...args),[yaw,pitch,head,local]);
                fs.writeFileSync(path.join(out,key+'-'+frame+'-'+name+'.png'),Buffer.from(bytes,'base64'));
            }
        }
        console.log(key,'rendered');
    }
    fs.writeFileSync(path.join(out,'sha256'),digest);
}
