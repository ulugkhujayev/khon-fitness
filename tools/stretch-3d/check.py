#!/usr/bin/env python3
"""Check the shipped GLB using only the Python standard library."""
import hashlib
import json
from pathlib import Path
import struct
import sys

from cycle import COUNT, LAST, PEAK

COMPONENT={5120:'b',5121:'B',5122:'h',5123:'H',5125:'I',5126:'f'}
WIDTH={'SCALAR':1,'VEC2':2,'VEC3':3,'VEC4':4,'MAT4':16}


def require(condition,message):
    if not condition:
        raise ValueError(message)


class GLB:
    def __init__(self,path):
        b=Path(path).read_bytes()
        self.size=len(b)
        magic,version,length,n,kind=struct.unpack_from('<4sIIII',b)
        require((magic,version,length,kind)==(b'glTF',2,len(b),0x4E4F534A),'invalid GLB header')
        self.doc=json.loads(b[20:20+n])
        size,kind=struct.unpack_from('<II',b,20+n)
        require(kind==0x004E4942 and size==len(b)-28-n,'invalid binary chunk')
        self.bin=memoryview(b)[28+n:]

    def view(self,i):
        view=self.doc['bufferViews'][i]
        require(view['buffer']==0,'external buffer')
        start=view.get('byteOffset',0)
        require(start+view['byteLength']<=len(self.bin),'buffer view outside binary chunk')
        return self.bin[start:start+view['byteLength']]

    def values(self,i):
        a=self.doc['accessors'][i]
        fmt=struct.Struct('<'+COMPONENT[a['componentType']]*WIDTH[a['type']])
        if 'bufferView' in a:
            view=self.doc['bufferViews'][a['bufferView']]
            data=self.view(a['bufferView'])
            stride=view.get('byteStride',fmt.size)
            values=[fmt.unpack_from(data,a.get('byteOffset',0)+j*stride) for j in range(a['count'])]
        else:
            values=[(0,)*WIDTH[a['type']]]*a['count']
        if 'sparse' in a:
            sparse=a['sparse']
            idx=sparse['indices']
            index=struct.Struct('<'+COMPONENT[idx['componentType']])
            indices=self.view(idx['bufferView'])
            src=sparse['values']
            data=self.view(src['bufferView'])
            last=-1
            for row in range(sparse['count']):
                j,=index.unpack_from(indices,idx.get('byteOffset',0)+row*index.size)
                require(last<j<a['count'],'invalid sparse index')
                values[j]=fmt.unpack_from(data,src.get('byteOffset',0)+row*fmt.size)
                last=j
        return values


def dimensions(data,mime):
    if mime=='image/png':
        require(data[:8]==b'\x89PNG\r\n\x1a\n','invalid PNG')
        return struct.unpack_from('>II',data,16)
    require(mime=='image/jpeg' and data[:2]==b'\xff\xd8','unsupported embedded image')
    i=2
    while i<len(data):
        while data[i]==255:
            i+=1
        marker=data[i];i+=1
        length=struct.unpack_from('>H',data,i)[0]
        if marker in [0xC0,0xC1,0xC2]:
            h,w=struct.unpack_from('>HH',data,i+3)
            return w,h
        i+=length
    raise ValueError('JPEG has no frame')


def check_portrait(glb, mesh, attrs, split):
    uv = glb.values(attrs["TEXCOORD_0"])
    glow = glb.values(attrs["TEXCOORD_1"])
    require(
        max(v for _, v in uv[:split]) <= 608 / 1024
        and max(u for u, _ in uv[split:]) > 0.95
        and min(u for u, _ in uv[split:]) < 0.1
        and max(v for _, v in uv[split:]) > 0.96
        and all(min(p) > 0.998 for p in glow[split:]),
        "missing portrait texture or misplaced muscle mask",
    )
    join = mesh["extras"].get("neckJoin", [])
    expected = [i for i, (x, y) in enumerate(glow[:split]) if x > 0.5 and y == 486 / 1024]
    require(
        isinstance(join, list) and all(type(i) is int for i in join)
        and len(expected) == 26 and sorted(join) == expected,
        "incomplete neck attachment",
    )
    head = next(i for i, node in enumerate(glb.doc["nodes"]) if node["name"] == "Bip01_Head")
    joints = glb.values(attrs["JOINTS_0"])
    weights = glb.values(attrs["WEIGHTS_0"])
    pos = glb.values(attrs["POSITION"])
    normals = glb.values(attrs["NORMAL"])
    require(len({tuple(round(v, 6) for v in pos[i]) for i in join}) == 24, "open neck ring")

    def identity(i):
        return tuple(round(v, 6) for v in pos[i] + normals[i])

    pins = {identity(i) for i in join}
    matched = [i for i in range(split, len(pos)) if identity(i) in pins]
    require({identity(i) for i in matched} == pins, "open neck or split normal")
    require(all(joints[i][0] == head and weights[i][0] == 1 for i in join + matched), "moving neck attachment")
    return set(join + matched)


def check_player(glb, folder):
    d = glb.doc
    mesh, pad = d["meshes"]
    extra = mesh.get("extras", {})
    split = extra.get("portraitStart", 0)
    joints = d["skins"][0]["joints"]
    require(joints == list(range(len(joints))), "expected joints in scene order")
    require(any(d["nodes"][i]["name"] == "Bip01_Head" for i in joints), "missing head joint")
    require(0 < split < 32768, "missing portrait split")
    names = extra.get("targetNames", [])
    require(names[-2:] == ["inhale", "blink"], "expression targets missing")
    require(len(mesh["primitives"]) == len(pad["primitives"]) == 1, "one primitive per model part required")
    body = mesh["primitives"][0]
    attrs = body["attributes"]
    layout = {
        "POSITION": (5126, "VEC3"),
        "NORMAL": (5126, "VEC3"),
        "JOINTS_0": (5121, "VEC4"),
        "WEIGHTS_0": (5126, "VEC4"),
        "COLOR_0": (5123, "VEC4"),
        "TEXCOORD_0": (5126, "VEC2"),
        "TEXCOORD_1": (5126, "VEC2"),
    }
    n = d["accessors"][attrs["POSITION"]]["count"]
    require(split < n <= 32768 and len(body["targets"]) == len(names), "incomplete athlete or excessive light map size")
    require(d["accessors"][attrs["COLOR_0"]].get("normalized"), "expected normalized vertex colors")
    for key, (component, width) in layout.items():
        a = d["accessors"][attrs[key]]
        require(
            (a["componentType"], a["type"], a["count"]) == (component, width, n), "attribute layout: " + key
        )
        require(
            not a.get("byteOffset") and not d["bufferViews"][a["bufferView"]].get("byteStride"),
            "packed attribute required: " + key,
        )
    for part in (body, pad["primitives"][0]):
        require(d["accessors"][part["indices"]]["componentType"] == 5123, "expected 16-bit triangles")
    indices = [v[0] for v in glb.values(body["indices"])]
    start = next((i for i, v in enumerate(indices) if v >= split), len(indices))
    require(
        0 < start < len(indices) and start % 3 == 0 and min(indices[start:]) >= split and max(indices) < n,
        "portrait indices must come last",
    )
    fixed = check_portrait(glb, mesh, attrs, split)
    bones = {node["name"]: i for i, node in enumerate(d["nodes"]) if "name" in node}
    eyes = (bones.get("Bip01_REye"), bones.get("Bip01_LEye"))
    expected = (bones["Bip01_Head"], *eyes)
    skin = glb.values(attrs["JOINTS_0"])
    groups = []
    for i in range(start, len(indices), 3):
        triangle = {skin[index][0] for index in indices[i:i + 3]}
        require(len(triangle) == 1, "face shares a triangle with an eye")
        bone = triangle.pop()
        if not groups or groups[-1] != bone:
            groups.append(bone)
    require(tuple(groups) == expected, "expected the head and both eyes in order")
    for i, shape in enumerate(body["targets"]):
        entry = d["accessors"][shape["POSITION"]]
        sparse = entry["sparse"]
        index = sparse["indices"]
        require(
            index["componentType"] == 5123 and entry["count"] == n and "bufferView" not in entry,
            "expected sparse position deltas",
        )
        values = glb.view(index["bufferView"])
        require(fixed.isdisjoint(index for (index,) in struct.iter_unpack("<H", values)), "moving neck attachment")
        first = struct.unpack_from("<H", values)[0]
        last = struct.unpack_from("<H", values, 2 * (sparse["count"] - 1))[0]
        require(
            first >= split if i == len(names) - 1 else last < split,
            "expression or body target crosses portrait split",
        )
    images = [i for i in d["images"] if i.get("name") == "kit"]
    require(len(images) == 1, "missing outfit texture")
    base = glb.view(images[0]["bufferView"])
    require(dimensions(base, "image/png") == (1024, 1024), "wrong default outfit size")
    outfits = {hashlib.sha256(base).digest()}
    for variant in ("ember", "iris"):
        data = (folder / "kits" / f"{variant}.png").read_bytes()
        require(dimensions(data, "image/png") == (1024, 1024), "wrong outfit texture size")
        outfits.add(hashlib.sha256(data).digest())
    require(len(outfits) == 3, "duplicate outfit")
    digests = set()
    targets = None
    for clip in d["animations"]:
        label = clip["name"]
        light=(folder/"light"/(label+".png")).read_bytes()
        require(dimensions(light,"image/png")== (1024,1024) and light[24:26]==bytes((8,2)) and b"tEXtmat-shadow\0" not in light,
                "invalid vertex lighting: "+label)
        data = (folder / "shade" / (label + ".png")).read_bytes()
        require(
            dimensions(data, "image/png") == (1024, 1024) and data[24:26] == bytes((8, 2))
            and b"tEXtmat-shadow\0" + label.encode("ascii") in data,
            "invalid mat shadow: " + label,
        )
        meta = clip.get("extras", {})
        phases = meta.get("phasesMs", [])
        times = meta.get("keyTimes", [])
        hulls = meta.get("hullCm", [])
        require(
            len(phases) == 4 and min(phases) >= 0 and min(phases[1::2]) > 0 and max(phases) <= 30000,
            "invalid phases: " + label,
        )
        require(
            len(times) == COUNT
            and times[0] == 0
            and times[-1] == 10000
            and all(a < b for a, b in zip(times, times[1:])),
            "invalid pacing: " + label,
        )
        require(
            len(hulls) in (1, 21)
            and all(len(h) >= 12 and len(h) % 3 == 0 and max(map(abs, h)) <= 400 for h in hulls),
            "missing camera bounds: " + label,
        )
        require(
            abs(times[PEAK] * sum(phases) - (phases[0] / 2 + phases[1] + phases[2] / 2) * 10000) <= sum(phases),
            "peak outside the hold: " + label,
        )
        paths = set()
        distinct_release = False
        lids = []
        digest = hashlib.sha256()
        for channel in sorted(clip["channels"], key=lambda c: (c["target"]["node"], c["target"]["path"])):
            target = channel["target"]
            paths.add((target["node"], target["path"]))
            sample = clip["samplers"][channel["sampler"]]
            output = d["accessors"][sample["output"]]
            width = {"rotation": "VEC4", "translation": "VEC3", "weights": "SCALAR"}[target["path"]]
            require(
                output["componentType"] == 5126
                and output["type"] == width
                and not output.get("byteOffset")
                and not d["bufferViews"][output["bufferView"]].get("byteStride"),
                "unpacked animation: " + label,
            )
            rows = glb.values(sample["output"])
            stride = len(names) if target["path"] == "weights" else 1
            require(len(rows) == COUNT * stride, "incomplete cycle: " + label)
            for start, end in zip(rows[:stride], rows[-stride:]):
                if target["path"] == "rotation" and sum(a * b for a, b in zip(start, end)) < 0:
                    end = tuple(-a for a in end)
                require(all(abs(a - b) < 1e-5 for a, b in zip(start, end)), "open cycle: " + label)
            if target["path"] == "weights":
                lids = [round(row[0] * 1000) for row in rows[stride - 1::stride]]
            elif target["node"] not in eyes:
                digest.update(glb.view(output["bufferView"]))
                if target["path"] == "rotation":
                    distinct_release |= any(
                        abs(sum(a * b for a, b in zip(rows[i], rows[LAST - i]))) < 0.9998
                        for i in range(1, PEAK)
                    )
        require(distinct_release, "release repeats the entry: " + label)
        if targets is None:
            targets = paths
        require(len(paths) == len(clip["channels"]) and paths == targets, "inconsistent tracks: " + label)
        require(digest.digest() not in digests, "duplicate motion: " + label)
        digests.add(digest.digest())
        require(all((eye, "rotation") in paths for eye in eyes), "missing gaze: " + label)
        require(
            len(lids) == COUNT and lids == meta.get("eyelids") and all(0 <= h <= 250 for h in lids),
            "inconsistent eyelids: " + label,
        )


def check(path):
    glb=GLB(path); d=glb.doc; acc=d['accessors']
    require(d['asset']['version']=='2.0' and len(d['buffers'])==1 and 'uri' not in d['buffers'][0],'embedded glTF 2.0 required')
    require(set(d.get('extensionsUsed',[]))<={'KHR_materials_emissive_strength'},'unsupported glTF extension')
    require(len(d['skins'])==1,'expected one shared skin')
    joints=d['skins'][0]['joints']
    require(len(set(joints))==len(joints)<=120,'joint count exceeds limit')
    require(len(d['materials'])<=8,'material count exceeds limit')
    require(glb.size<=15000000,'file exceeds 15 MB')
    require(sum(n.get('name')=='mat' for n in d['nodes'])==1,'expected one mat node')
    avatars=[n for n in d['nodes'] if 'skin' in n]
    require(len(avatars)==1 and avatars[0]['name']=='Sports_Male_01','expected one Rocketbox mesh')
    require(all(d['nodes'][i]['name'].startswith('Bip01_') for i in joints),'unexpected skeleton')
    size=0;glow=None
    for i,im in enumerate(d['images']):
        require('uri' not in im,'external image')
        data=glb.view(im['bufferView'])
        w,h=dimensions(data,im['mimeType'])
        size=max(size,w,h)
        if im.get('name')=='glow':
            require(glow is None,'multiple glow images')
            glow=i
            require((w,h)==(1024,1024) and im['mimeType']=='image/png' and tuple(data[24:26])==(8,0),'glow must be an 8-bit gray 1024 PNG')
            require(bytes(data)==(path.parent/'glow/hipflexor.png').read_bytes(),'external glow differs from embedded image')
    require(size<=1024 and glow is not None,'texture contract failed')
    check_player(glb,path.parent)
    triangles=0;max_joints=0
    amber=(1,((159/255+.055)/1.055)**2.4,10/255/12.92)
    known_mat=set()
    for node in d['nodes']:
        if 'mesh' not in node:
            continue
        mat=node.get('name')=='mat'
        require(('skin' not in node if mat else node.get('skin')==0),'mesh skin mismatch')
        for prim in d['meshes'][node['mesh']]['primitives']:
            attrs=prim['attributes']
            count=acc[attrs['POSITION']]['count']
            indexes=acc[prim['indices']]['count'] if 'indices' in prim else count
            require(prim.get('mode',4)==4 and indexes%3==0,'expected triangle primitives')
            triangles+=indexes//3
            if mat:
                require(abs(max(v[1] for v in glb.values(attrs['POSITION'])))<1e-7,'mat top differs from zero')
                continue
            require({'JOINTS_0','WEIGHTS_0','TEXCOORD_1'}<=attrs.keys() and 'WEIGHTS_1' not in attrs and 'JOINTS_1' not in attrs,'skin or UV attribute mismatch')
            m=d['materials'][prim['material']]
            known_mat.add(prim['material'])
            info=m.get('emissiveTexture',{})
            require(info.get('texCoord')==1 and d['textures'][info['index']]['source']==glow,'material mask mismatch')
            require(all(abs(a-b)<1e-5 for a,b in zip(m['emissiveFactor'],amber,strict=True)),'emission differs from linear amber')
            for st in glb.values(attrs['TEXCOORD_1']):
                require(all(0<=x<=1 for x in st),'atlas outside unit square')
            joint_rows=glb.values(attrs['JOINTS_0'])
            weight_rows=glb.values(attrs['WEIGHTS_0'])
            divisor={5126:1,5123:65535,5121:255}[acc[attrs['WEIGHTS_0']]['componentType']]
            for js,ws in zip(joint_rows,weight_rows,strict=True):
                require(max(js)<len(joints) and min(ws)>=0 and abs(sum(ws)/divisor-1)<1e-4,'invalid joint or weight')
                max_joints=max(max_joints,sum(x>0 for x in ws))
    require(0<triangles<=150000 and 1<=max_joints<=4,'mesh exceeds limit')
    names=[a['name'] for a in d['animations']]
    expected={'hipflexor','wgs','needle','ninety','catcow','fold','elephant','plow','shoulderir'}
    require(len(names)==len(expected) and set(names)==expected,'clip names differ: '+str(names))
    masks={m.stem for m in (path.parent/'glow').glob('*.png')}
    require(masks==expected,'mask names differ: '+str(sorted(masks)))
    print(f'{len(names)} clips | {len(masks)} masks: '+', '.join(names))
    for clip in d['animations']:
        key=clip['name']
        mask=(path.parent/'glow'/f'{key}.png').read_bytes()
        require(dimensions(mask,'image/png')==(1024,1024) and mask[24:26]==bytes((8,0)),'expected 1024-square gray mask: '+key)
        root=d['skins'][0]['skeleton']
        require(any(c['target']=={'node':root,'path':'translation'} for c in clip['channels']),'missing root translation')
        for c in clip['channels']:
            sam=clip['samplers'][c['sampler']]
            times=glb.values(sam['input'])
            require(len(times)==COUNT and all(abs(t[0]-i/LAST)<1e-6 for i,t in enumerate(times)),'expected 61 cycle keys')
            width=1
            if c['target']['path']=='weights':
                mesh=d['meshes'][d['nodes'][c['target']['node']]['mesh']]
                width=len(mesh['primitives'][0]['targets'])
                require(width>0 and all(len(prim['targets'])==width for prim in mesh['primitives']),'invalid shape count')
            require(acc[sam['output']]['count']==COUNT*width and sam.get('interpolation','LINEAR')=='LINEAR','invalid baked channel')
        print(f'{key} {times[-1][0]:.3f} s | {len(times)} cycle keys | {len(clip["channels"])} channels')
    print(f'triangles {triangles} | joints {len(joints)} | max joints per vertex {max_joints} | materials {len(d["materials"])}')
    print(f'largest texture {size} px | file {glb.size} bytes | embedded images {len(d["images"])}')
    print('PASS')


if __name__=='__main__':
    try:
        check(Path(sys.argv[1]))
    except (OSError,ValueError,KeyError,IndexError,struct.error) as error:
        sys.exit(f'FAIL: {error}')
