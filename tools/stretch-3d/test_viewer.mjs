import assert from 'node:assert/strict';
import {pathToFileURL} from 'node:url';
import {clips} from './reel.mjs';

async function restartGraphics(page) {
    await page.evaluate(async()=>{
        const canvas=window.player.canvas;
        const extension=canvas.getContext('webgl2').getExtension('WEBGL_lose_context');
        const event=name=>new Promise(done=>canvas.addEventListener(name,()=>done(),{once:true}));
        const lost=event('webglcontextlost'), restored=event('webglcontextrestored');
        extension.loseContext();
        await lost;
        await new Promise(requestAnimationFrame);
        extension.restoreContext();
        await restored;
    });
}

export async function testViewer(browser,filename) {
    const page=await browser.newPage();
    const errors=[];
    page.on('pageerror',e=>errors.push(e.message));
    await page.setRequestInterception(true);
    page.on('request',request=>{
        const protocol=new URL(request.url()).protocol;
        if(['file:', 'blob:', 'data:'].includes(protocol)) return request.continue();
        errors.push('Unexpected network request '+request.url());
        return request.abort();
    });
    await page.emulateMediaFeatures([{name:'prefers-reduced-motion',value:'reduce'}]);
    await page.setViewport({width:920,height:850});
    await page.goto(pathToFileURL(filename).href);
    const waitFor=key=>page.waitForFunction(expected=>{
        const stage=document.getElementById('stage');
        return stage.dataset.stretch===expected && !document.getElementById('status').textContent;
    },{},key);
    const frame=()=>page.evaluate(async()=>{
        await new Promise(done=>requestAnimationFrame(()=>requestAnimationFrame(done)));
        const canvas=window.player.canvas;
        const gl=canvas.getContext('webgl2');
        if(gl.getError()!==gl.NO_ERROR) throw Error('Invalid WebGL state');
        const image=canvas.toDataURL('image/jpeg',.7);
        if(image.length<13000) throw Error('Empty frame');
        const hash=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(image));
        return Array.from(new Uint8Array(hash)).join(',');
    });
    try {
        await waitFor(clips[0][0]);
        const start=await frame();
        assert.equal(start,await frame(),'Pause moved the model');
        const holds=new Set();
        for(const [index,[key]] of clips.entries()) {
            await waitFor(key);
            const first=await frame();
            holds.add(first);
            await page.click('#mirror');
            assert.notEqual(first,await frame(),key+' did not mirror');
            await page.click('#mirror');
            assert.equal(first,await frame(),key+' did not return to its original view');
            const seek=async value=>{
                await page.$eval('#seek',(e,v)=>{e.value=v; e.dispatchEvent(new Event('input'));},value);
                return frame();
            };
            const entry=await seek(2500);
            const release=await seek(7500);
            assert.equal(new Set([first,entry,release]).size,3,key+' did not move through a full cycle');
            await page.click('#mirror');
            assert.notEqual(release,await frame(),key+' did not mirror on the way back');
            await page.click('#mirror');
            assert.equal(release,await frame(),key+' lost its place on the way back');
            assert.notEqual(await seek(9999),first,key+' did not leave the hold');
            assert.equal(release,await seek(7500),key+' did not restore the release');
            if(index+1<clips.length) await page.click('#next');
        }
        assert.equal(holds.size,clips.length);
        await page.click('#next');
        await waitFor('hipflexor');
        assert.equal(start,await frame(),'Returning to the first stretch changed it');
        for(const control of ['#muscles','#muscles','[data-angle="180"]','#in']) {
            const before=await frame();
            await page.click(control);
            assert.notEqual(before,await frame(),control);
        }
        await page.click('#reset');
        assert.equal(start,await frame(),'Reset changed the pose');
        const box=await page.$eval('#stage',element=>{
            const bounds=element.getBoundingClientRect();
            return [bounds.x+bounds.width/2,bounds.y+bounds.height/2];
        });
        await page.mouse.move(...box);
        await page.mouse.down();
        await page.mouse.move(box[0]+83,box[1]-34,{steps:5});
        await page.mouse.up();
        const dragged=await frame();
        assert.notEqual(start,dragged,'Dragging did not rotate the model');
        await page.mouse.wheel({deltaY:-128});
        assert.notEqual(dragged,await frame(),'Scrolling did not zoom');
        await page.click('#reset');
        assert.equal(start,await frame(),'Camera did not return to the first view');
        const colors=new Set([start]);
        for(const kit of ['ember','iris']) {
            await page.click('[data-kit="'+kit+'"]');
            const before=Array.from(colors).at(-1);
            const until=Date.now()+4000;
            let next=await frame();
            while(next===before && Date.now()<until) next=await frame();
            colors.add(next);
        }
        assert.equal(colors.size,3);
        for(const button of ['#mirror','#muscles','[data-angle="180"]','#in']) await page.click(button);
        await page.$eval('#seek',e=>{e.value=8450; e.dispatchEvent(new Event('input'));});
        const paused=await frame();
        await restartGraphics(page);
        await waitFor('hipflexor');
        assert.equal(await page.$eval('#seek',e=>e.value),'8450','Graphics restart lost the return pose');
        assert.equal(await frame(),paused,'Graphics restart lost the camera or clothing');
        const finishOldLoad=await page.evaluateHandle(async()=>{
            let loaded,release;
            const ready=new Promise(done=>loaded=done);
            const blocked=new Promise(done=>release=done);
            const select=window.player.select;
            window.player.select=async(...args)=>{
                const period=await select(...args);
                loaded();
                await blocked;
                return period;
            };
            const list=document.querySelectorAll('#titles button');
            list[1].click();
            await ready;
            list[2].click();
            return release;
        });
        await restartGraphics(page);
        await waitFor('needle');
        await page.$eval('#seek',e=>{e.value=7800; e.dispatchEvent(new Event('input'));});
        const latest=await frame();
        await page.evaluate(release=>release(),finishOldLoad);
        await finishOldLoad.dispose();
        await waitFor('needle');
        assert.equal(await frame(),latest,'Old selection replaced the restored stretch');
        await page.click('#speed');
        await page.click('#play');
        const progress=await page.$eval('#seek',e=>e.value);
        await page.waitForFunction(value=>document.getElementById('seek').value!==value,{},progress);
        await page.click('#play');
        await page.evaluate(()=>{
            const list=document.querySelectorAll('#titles button');
            for(const i of [3,6,1,8,5]) list[i].click();
        });
        await waitFor('fold');
        await page.setViewport({width:360,height:780,isMobile:true,hasTouch:true});
        await waitFor('hipflexor');
        await page.select('#pick','2');
        await waitFor('needle');
        assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
        assert.deepEqual(errors,[]);
        console.log('PASS offline viewer, nine distinct motions and mirrors, controls, graphics recovery and phone layout');
    } finally {
        await page.close();
    }
}
