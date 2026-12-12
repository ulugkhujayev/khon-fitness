export function createPlayer({sources, width, height, images}) {
    const {T, asset, man, mat, skull, seek} = window.stretchRig;
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const gl = canvas.getContext('webgl2', {antialias:true, preserveDrawingBuffer:true, alpha:false});
    if (!gl) throw Error('WebGL 2 is unavailable');
    function program(name) {
        const handle = gl.createProgram();
        for (const [kind,suffix] of [[gl.VERTEX_SHADER,'vert'],[gl.FRAGMENT_SHADER,'frag']]) {
            const shader = gl.createShader(kind);
            gl.shaderSource(shader,sources[name+'.'+suffix]);
            gl.compileShader(shader);
            if (!gl.getShaderParameter(shader,gl.COMPILE_STATUS)) throw Error(gl.getShaderInfoLog(shader));
            gl.attachShader(handle,shader);
        }
        gl.linkProgram(handle);
        if (!gl.getProgramParameter(handle,gl.LINK_STATUS)) throw Error(gl.getProgramInfoLog(handle));
        return handle;
    }
    const room=program('studio'), pad=program('mat'), athlete=program('athlete');
    const locations = new Map();
    function loc(program,key) {
        if(!locations.has(program)) locations.set(program,new Map());
        const entries=locations.get(program);
        if(!entries.has(key)) entries.set(key,gl.getUniformLocation(program,key));
        return entries.get(key);
    }
    function buffer(data, kind=gl.ARRAY_BUFFER) {
        const handle=gl.createBuffer();
        gl.bindBuffer(kind,handle);
        gl.bufferData(kind,data,gl.STATIC_DRAW);
        return handle;
    }
    function attribute(id, handle, n, stride=0, offset=0, type=gl.FLOAT, normalized=false) {
        gl.bindBuffer(gl.ARRAY_BUFFER,handle);
        gl.enableVertexAttribArray(id);
        gl.vertexAttribPointer(id,n,type,normalized,stride,offset);
    }
    const textures=Array.from({length:4},()=>gl.createTexture());
    async function texture(unit,source) {
        let image=source;
        if(typeof source==='string') {
            const data=images ? images[source] : await (await fetch(source)).blob();
            if(!data) throw Error('Missing texture '+source);
            image=await createImageBitmap(data);
        }
        gl.activeTexture(gl.TEXTURE0+unit);
        gl.bindTexture(gl.TEXTURE_2D,textures[unit]);
        gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA,gl.RGBA,gl.UNSIGNED_BYTE,image);
        for(const axis of [gl.TEXTURE_WRAP_S,gl.TEXTURE_WRAP_T]) gl.texParameteri(gl.TEXTURE_2D,axis,gl.CLAMP_TO_EDGE);
        gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MIN_FILTER,unit===0?gl.LINEAR_MIPMAP_LINEAR:gl.LINEAR);
        gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MAG_FILTER,gl.LINEAR);
        if(unit===0) gl.generateMipmap(gl.TEXTURE_2D);
        if(image!==source) image.close();
    }
    const geometry=man.geometry, attr=geometry.attributes;
    const count=asset.parser.json.meshes[0].extras.portraitStart;
    const indices=geometry.index.array;
    const bodyIndices=indices.findIndex(v=>v>=count);
    const uv=buffer(attr.uv.array),muscles=buffer(attr.uv1.array),colors=buffer(attr.color.array);
    const faces=buffer(indices,gl.ELEMENT_ARRAY_BUFFER);
    const floor=buffer(mat.geometry.attributes.position.array), normals=buffer(mat.geometry.attributes.normal.array);
    const padIndices=buffer(mat.geometry.index.array,gl.ELEMENT_ARRAY_BUFFER);
    const morph=geometry.morphAttributes.position;
    const coefficients=morph.slice(0,-2).map(({array})=>{
        const active=[];
        for(let i=0;i<3*count;i+=3) {
            if(array[i]||array[i+1]||array[i+2]) active.push(i);
        }
        return new Uint32Array(active);
    });
    const deformed=new Float64Array(count*3);
    const lastKey=60;
    const dynamic=new Float32Array(count*(lastKey+1)*9);
    const still=new Float32Array(attr.position.count*9);
    for(let i=count;i<attr.position.count;i++) for(let k=0;k<3;k++) {
        still[i*9+k]=attr.position.array[i*3+k];
        still[i*9+3+k]=attr.normal.array[i*3+k];
        still[i*9+6+k]=morph.at(-1).array[i*3+k];
    }
    for(const i of asset.parser.json.meshes[0].extras.neckJoin||[]) {
        still.set(attr.position.array.subarray(i*3,i*3+3),i*9);
        still.set(attr.normal.array.subarray(i*3,i*3+3),i*9+3);
    }
    const head=buffer(still), body=gl.createBuffer();
    const portraitParts=[];
    const lids=new Float32Array(lastKey+1);
    for(let i=bodyIndices;i<indices.length;i+=3) {
        const joint=attr.skinIndex.getX(indices[i]);
        if(portraitParts.at(-1)?.joint!==joint) {
            portraitParts.push({joint,first:i,count:0,matrices:[]});
        }
        portraitParts.at(-1).count+=3;
    }
    if(portraitParts.length!==3||man.skeleton.bones[portraitParts[0].joint]!==skull) {
        throw Error('Expected a face and two eyes');
    }
    const weld=new Int32Array(count), registry=new Map();
    for(let i=0;i<count;i++) {
        const key=attr.position.array.slice(i*3,i*3+3).map(x=>Math.round(x*1e5)).join('/');
        if (!registry.has(key)) registry.set(key,i*9);
        weld[i]=registry.get(key);
    }
    const point=new T.Vector3(), second=new T.Vector3();
    const a=new T.Vector3(), b=new T.Vector3(), c=new T.Vector3();
    function bake(frame) {
        seek(frame/lastKey);
        lids[frame]=man.morphTargetInfluences.at(-1);
        for(const {joint,matrices} of portraitParts) {
            const bone=man.skeleton.bones[joint];
            matrices[frame]=new T.Matrix4().multiplyMatrices(bone.matrixWorld,man.skeleton.boneInverses[joint]).toArray();
        }
        const row=frame*count*9;
        deformed.set(attr.position.array.subarray(0,deformed.length));
        for(let mode=0;mode<coefficients.length;mode++) {
            const weight=man.morphTargetInfluences[mode];
            if(!weight) continue;
            const active=coefficients[mode];
            const offsets=morph[mode].array;
            for(let n=0;n<active.length;n++) {
                const i=active[n];
                deformed[i]+=weight*offsets[i];
                deformed[i+1]+=weight*offsets[i+1];
                deformed[i+2]+=weight*offsets[i+2];
            }
        }
        const breath=morph.at(-2);
        for(let i=0;i<count;i++) {
            point.fromArray(deformed,3*i);
            if(breath.getY(i)!==0) second.fromBufferAttribute(breath,i).add(point);
            man.applyBoneTransform(i,point).toArray(dynamic,row+9*i);
            if(breath.getY(i)!==0) man.applyBoneTransform(i,second).sub(point).toArray(dynamic,row+9*i+6);
        }
        for(let j=0;j<bodyIndices;j+=3) {
            a.fromArray(dynamic,row+weld[indices[j]]);
            b.fromArray(dynamic,row+weld[indices[j+1]]).sub(a);
            c.fromArray(dynamic,row+weld[indices[j+2]]).sub(a);
            b.cross(c);
            for(let k=0;k<3;k++) {
                const n=row+weld[indices[j+k]]+3;
                dynamic[n]+=b.x;
                dynamic[n+1]+=b.y;
                dynamic[n+2]+=b.z;
            }
        }
        for(let i=0;i<count;i++) a.fromArray(dynamic,row+weld[i]+3).normalize().toArray(dynamic,row+i*9+3);
    }

    let stage, period, alternating, checkFrame, currentKit;
    async function outfit(kit) {
        if(currentKit===kit) return;
        await texture(0,kit==='lagoon'?man.material.map.image:'/kits/'+kit+'.png');
        currentKit=kit;
        checkFrame=true;
    }
    async function select(key,kit) {
        await window.selectClip(key);
        await Promise.all([
            outfit(kit), texture(1,'/glow/'+key+'.png'), texture(2,'/shade/'+key+'.png'),
            loc(athlete,'visibility')!==null && texture(3,'/light/'+key+'.png'),
        ]);
        checkFrame=true;
        alternating=key==='elephant';
        stage=asset.parser.json.animations.find(a=>a.name===key).extras;
        if(stage.keyTimes.length!==lastKey+1) throw Error('Missing cycle times');
        period=stage.phasesMs.reduce((s,t)=>s+t);
        dynamic.fill(0);
        for(let frame=0;frame<=lastKey;frame++) bake(frame);
        gl.bindBuffer(gl.ARRAY_BUFFER,body);
        gl.bufferData(gl.ARRAY_BUFFER,dynamic,gl.STATIC_DRAW);
        return period;
    }
    function playhead(ms) {
        const scale=10000*(ms%period)/period;
        const keys=stage.keyTimes;
        const i=Math.max(1,keys.findIndex(k=>k>=scale));
        const duration=keys[i]-keys[i-1];
        const u=(scale-keys[i-1])/duration;
        const seam=keys[1]+keys[lastKey]-keys[lastKey-1];
        const start=2*duration/(i===1 ? seam : keys[i]-keys[i-2]);
        const end=2*duration/(i===lastKey ? seam : keys[i+1]-keys[i-1]);
        return i-1 + u*u*(3-2*u) + u*(1-u)*((1-u)*start-u*end);
    }
    const identity=new T.Matrix4().toArray();
    function bindPose(mesh,frame) {
        const vao=gl.createVertexArray();
        gl.bindVertexArray(vao);
        const step=mesh===body?count*36:0;
        const offsets=[frame,frame+1,(frame+lastKey-1)%lastKey,(frame+2)%lastKey];
        for(let i=0;i<4;i++) attribute(i,mesh,3,36,offsets[i]*step);
        for(let i=4;i<8;i++) attribute(i,mesh,3,36,offsets[i%2]*step+(i<6?12:24));
        attribute(8,uv,2);
        attribute(9,muscles,2);
        attribute(10,colors,4,0,0,gl.UNSIGNED_SHORT,true);
        if(mesh===body) {
            attribute(11,head,3,36,0);
            attribute(12,head,3,36,12);
        }
        gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,faces);
        return vao;
    }
    const floorArray=gl.createVertexArray();
    gl.bindVertexArray(floorArray);
    attribute(0,floor,3);
    attribute(1,normals,3);
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,padIndices);
    const arrays=Array.from({length:lastKey},(_,i)=>bindPose(body,i));
    const portrait=bindPose(head,0);
    gl.bindVertexArray(null);
    function pose(vao,model,expression,start,n) {
        gl.uniformMatrix4fv(loc(athlete,'model'),false,model);
        gl.uniform1f(loc(athlete,'expression'),expression);
        gl.bindVertexArray(vao);
        gl.drawElements(gl.TRIANGLES,n,gl.UNSIGNED_SHORT,start*2);
    }

    const camera=new T.PerspectiveCamera(26,width/height,.05,24);
    function fit(yaw,pitch,hull,side) {
        const a=yaw*Math.PI/180,e=pitch*Math.PI/180;
        const dir=new T.Vector3(Math.sin(a)*Math.cos(e),Math.sin(e),Math.cos(a)*Math.cos(e));
        const right=new T.Vector3(Math.cos(a),0,-Math.sin(a));
        const up=dir.clone().cross(right);
        const v=Math.tan(camera.fov*Math.PI/360)*.835,h=v*camera.aspect*1.054;
        let left=10,bottom=10,far=10,top=-10,near=-10,r=-10;
        for(let i=0;i<hull.length;i+=3) {
            const p=point.fromArray(hull,i).multiplyScalar(.01);
            p.x*=side;
            const x=p.dot(right),y=p.dot(up),z=p.dot(dir);
            left=Math.min(left,x-z*h); r=Math.max(r,x+z*h);
            bottom=Math.min(bottom,y-z*v); top=Math.max(top,y+z*v);
            far=Math.min(far,z);near=Math.max(near,z);
        }
        const depth=(near+far)/2;
        const distance=Math.max((r-left+.024)/(2*h),(top-bottom+.024)/(2*v),near+.07)-depth;
        const center=right.multiplyScalar((left+r)/2).addScaledVector(up,(top+bottom)/2+distance*.010).addScaledVector(dir,depth);
        return {center,dir,distance};
    }
    function frameCamera(yaw,pitch,zoom,key,side) {
        const last=stage.hullCm.length-1;
        const pos=last*key/lastKey;
        const i=Math.floor(pos),u=pos-i,v=1-u;
        const weights=last ? [v**3/6,(4-6*u*u+3*u**3)/6,(4-6*v*v+3*v**3)/6,u**3/6] : [1];
        const center=new T.Vector3();
        let distance=0,dir;
        for(const [n,weight] of weights.entries()) {
            const j=last?i-1+n:0;
            const frame=fit(yaw,pitch,stage.hullCm[last?(j+last)%last:0],side);
            center.addScaledVector(frame.center,weight);
            distance+=frame.distance*weight;
            dir=frame.dir;
        }
        camera.position.copy(center).addScaledVector(dir,distance/zoom);
        camera.lookAt(center);
        camera.updateMatrixWorld(true);
        return new T.Matrix4().multiplyMatrices(camera.projectionMatrix,camera.matrixWorldInverse);
    }
    function paint({ms,yaw,pitch,zoom=1,highlight=true,mirror=false,hold=false}) {
        const key=hold?lastKey/2:playhead(ms);
        const side=mirror?-1:1;
        const matrix=frameCamera(yaw,pitch,zoom,key,side);
        const start=Math.min(lastKey-1,Math.floor(key));
        const f=key-start;
        gl.disable(gl.CULL_FACE);
        gl.disable(gl.DEPTH_TEST);
        gl.clear(gl.DEPTH_BUFFER_BIT);
        gl.bindVertexArray(null);
        gl.useProgram(room);
        gl.uniformMatrix4fv(loc(room,'camera'),false,matrix.elements);
        gl.uniform3fv(loc(room,'eye'),camera.position.toArray());
        gl.drawArrays(gl.TRIANGLES,0,3);
        gl.enable(gl.DEPTH_TEST);
        gl.enable(gl.CULL_FACE);
        gl.frontFace(mirror?gl.CW:gl.CCW);
        gl.useProgram(pad);
        gl.uniformMatrix4fv(loc(pad,'camera'),false,matrix.elements);
        gl.uniform1f(loc(pad,'side'),side);
        gl.uniform1i(loc(pad,'shade'),2);
        gl.uniform2f(loc(pad,'tile'),start,f);
        gl.bindVertexArray(floorArray);
        if(camera.position.y>0) gl.drawElements(gl.TRIANGLES,mat.geometry.index.count,gl.UNSIGNED_SHORT,0);
        gl.useProgram(athlete);
        gl.uniformMatrix4fv(loc(athlete,'camera'),false,matrix.elements);
        gl.uniform1f(loc(athlete,'side'),side);
        gl.uniform1i(loc(athlete,'surface'),0);
        gl.uniform1i(loc(athlete,'muscle'),1);
        gl.uniform1i(loc(athlete,'visibility'),3);
        gl.uniform1i(loc(athlete,'keyframe'),start);
        gl.uniform1i(loc(athlete,'highlightMode'),highlight?(alternating?2:1):0);
        gl.uniform3fv(loc(athlete,'eye'),camera.position.toArray());
        gl.uniform1f(loc(athlete,'fraction'),f);
        const blend=f*f*(3-2*f);
        function rotation({matrices}) {
            return matrices[start].map((value,k)=>{
                const next=matrices[start+1][k];
                const left=next-matrices[(start+lastKey-1)%lastKey][k];
                const right=matrices[(start+2)%lastKey][k]-value;
                return value*(1-blend) + next*blend + f*(1-f)*.5*((1-f)*left-f*right);
            });
        }
        const face=rotation(portraitParts[0]);
        gl.uniformMatrix4fv(loc(athlete,'skull'),false,face);
        pose(arrays[start],identity,.5-.5*Math.cos(Math.PI*2*ms/4200),0,bodyIndices);
        const t=ms/1000%11.8;
        const blink=t-(t<4?2.07:t<8?5.64:10.53);
        const amount=blink<0||blink>.207?0:blink<.078?blink/.078:(.207-blink)/.129;
        const rest=lids[start]+f*(lids[start+1]-lids[start]);
        const closure=rest+(1-rest)*amount*amount*(3-2*amount);
        for(const part of portraitParts) {
            pose(portrait,part===portraitParts[0]?face:rotation(part),closure,part.first,part.count);
        }
        if(checkFrame && gl.getError()!==0) throw Error('WebGL frame failed');
        checkFrame=false;
    }
    window.player={select,outfit,paint,canvas};
}
