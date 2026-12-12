"""Inspect the surface after applying the animations stored in the delivered GLB."""
import argparse
import ctypes
import json
import subprocess
import tempfile
from itertools import product
from pathlib import Path

import numpy as np
from PIL import Image
from scipy.spatial import ConvexHull
from check import GLB
from crossings import crossing_count
from geometry import unit
from cycle import COUNT, LAST, PEAK
from measure import Clip
from sources import HERE, disk_guard


def slices(p):
    specs = {"pelvis":([0,.91,-.005],[0,1,0],.19),"belly":([0,1.14,0],[0,1,0],.21),
             "chest":([0,1.35,0],[0,1,0],.22),"neck":([0,1.545,.005],[0,1,0],.094)}
    for side,sign in [("L",1),("R",-1)]:
        specs["thigh"+side]=([sign*.098,.74,0],[sign*.05,-1,0],.108)
        specs["upperarm"+side]=([sign*.303,1.34,-.01],[sign*.72,-.69,.02],.095)
    tris=p.reshape(-1,3,3)
    rings={}
    for name,(center,axis,radius) in specs.items():
        axis=unit(axis)
        dist=(tris-center)@axis
        rows,cols=np.nonzero((dist>0)!=np.roll(dist>0,-1,axis=1))
        nextcol=(cols+1)%3
        t=dist[rows,cols]/(dist[rows,cols]-dist[rows,nextcol])
        a=rows*3+cols
        b=rows*3+nextcol
        pts=p[a]+t[:,None]*(p[b]-p[a])
        keep=np.linalg.norm(pts-center,axis=1)<radius
        if name.startswith("thigh"):
            keep &= pts[:,0]*np.sign(center[0])>0
        if keep.sum()<6:
            raise ValueError(f"too few section edges at {name}")
        rings[name]=(a[keep],b[keep],t[keep,None])
    return rings


def area(points, ring):
    a,b,t=ring
    pts=points[a]+t*(points[b]-points[a])
    centered=pts-pts.mean(0)
    axes=np.linalg.svd(centered,full_matrices=False)[2][:2]
    return ConvexHull(centered@axes.T).volume


def regions(p):
    x,y,z=p.reshape(-1,3,3).mean(1).T
    groups={"face":y>1.56,"chest":(abs(x)<.185)&(y>1.01)&(y<1.49)}
    groups["shirt"]=(y>1.0)&(y<1.52)&(abs(x)<.37)
    groups["trousers"]=(y>.13)&(y<=1.)&(abs(x)<.23)
    for side,sign in [("L",1),("R",-1)]:
        groups["leg"+side]=(sign*x>0)&(y<.92)&(y>.14)
        groups["foot"+side]=(sign*x>0)&(y<.14)
        groups["arm"+side]=(sign*x>.24)&(y>1.015)
        groups["forearm"+side]=(sign*x>.38)&(sign*x<.585)&(y>1.015)
        groups["hand"+side]=sign*x>.585
    return groups


def region_pairs(key):
    pairs=[(part+side,other) for side in ("L","R") for part in ("hand","arm")
           for other in ("legL","legR","face","chest")]
    pairs += [("handL","armR"),("handR","armL"),("footL","legR"),("footR","legL"),("armL","armR")]
    if key in ("fold","elephant","plow","shoulderir"):
        pairs += [("shirt","trousers"),("forearmL","shirt"),("forearmR","shirt")]
    if key=="hipflexor":
        pairs += [(part+side,"shirt") for side in ("L","R") for part in ("hand","forearm")]
    return pairs


def hold_contacts(points,posed,key):
    x,y,z=points.T
    masks={'head':y>1.60,'seat':(abs(x)<.17)&(y>.76)&(y<1.02)}
    for side,sign in [('L',1),('R',-1)]:
        masks['foot'+side]=(sign*x>0)&(y<.14)
        masks['hand'+side]=sign*x>.585
        masks['knee'+side]=(sign*x>0)&(abs(y-.498)<.065)
    names={
        'hipflexor':['kneeR','footR','footL'], 'wgs':['handR','footR','footL'],
        'needle':['head','handR','handL','kneeR','kneeL','footR','footL'],
        'ninety':['seat','handR','handL','kneeR','kneeL','footR','footL'],
        'catcow':['handR','handL','kneeR','kneeL','footR','footL'],
        'fold':['handR','handL','footR','footL'],'elephant':['handR','handL','footR','footL'],
        'plow':['head','handR','handL','footR','footL'],'shoulderir':['footR','footL']}
    return {name:round(1000*float(posed[masks[name],1].min()),2) for name in names[key]}


def camera(points,yaw,pitch,size):
    a,e=np.radians([yaw,pitch])
    right=np.array([np.cos(a),0,-np.sin(a)])
    direction=np.array([np.sin(a)*np.cos(e),np.sin(e),np.cos(a)*np.cos(e)])
    up=np.cross(direction,right)
    screen=points@np.stack([right,up,direction]).T
    xy=screen[:,:2]
    xy-=(xy.min(0)+xy.max(0))/2
    xy*=.96*size/np.ptp(xy,axis=0).max()
    xy+=size/2
    return np.ascontiguousarray(screen)


def check(path,report,diagnostic,key_filter):
    with tempfile.TemporaryDirectory() as tmp:
        lib=Path(tmp)/"raster.so"
        subprocess.run(["cc","-O3","-shared","-fPIC",HERE/"inside_faces.c","-o",lib],check=True)
        render=ctypes.CDLL(str(lib)).render
        render.argtypes=[ctypes.c_int,ctypes.c_int,np.ctypeslib.ndpointer(np.float64,flags="C_CONTIGUOUS"),
                         np.ctypeslib.ndpointer(np.uint8,flags="C_CONTIGUOUS")]
        results={}
        views=[]
        for anim in GLB(path).doc["animations"]:
            key=anim["name"]
            if key_filter and key!=key_filter:
                continue
            clip=Clip(path,key)
            name,=clip.parts
            p=clip.parts[name][0][clip.indices[name]]
            rings=slices(p)
            rest={n:area(p,r) for n,r in rings.items()}
            groups=regions(p)
            pairs = region_pairs(key)
            _,ids=np.unique(p.round(6),axis=0,return_inverse=True)
            triangles=ids.reshape(-1,3)
            worst=[1,"",0]
            hits={}
            floor=10.
            hand_gap=0.
            for frame in range(COUNT):
                t=frame/LAST
                pts=clip.points(clip.transforms(t),t)[name][clip.indices[name]]
                tri=pts.reshape(-1,3,3)
                floor=min(floor,float(pts[:,1].min()))
                if key=="elephant":
                    hand_gap=max(hand_gap,*[float(tri[groups["hand"+s],:,1].min()) for s in ["L","R"]])
                for n,r in rings.items():
                    ratio=area(pts,r)/rest[n]
                    if ratio<worst[0]:
                        worst=[ratio,n,frame]
                for first,second in pairs:
                    count=crossing_count(tri[groups[first]],tri[groups[second]],triangles[groups[first]],triangles[groups[second]])
                    if count:
                        label=f"{first}/{second}"
                        hits[label]=hits.get(label,0)+count
                if frame == PEAK:
                    hold = hold_contacts(p, pts, key)
                if frame % (PEAK // 2) or frame == LAST:
                    continue
                for yaw,pitch in product(np.arange(16)*22.5,[-5,12,55]):
                    disk_guard()
                    size=768
                    pixels=np.zeros((size,size,3),np.uint8)
                    render(size,len(pts),camera(pts,yaw,pitch,size),pixels)
                    inside=np.count_nonzero(pixels[:,:,0]!=pixels[:,:,1])
                    figure=np.count_nonzero(pixels[:,:,0])
                    ratio=100*inside/figure
                    if diagnostic and ratio>max((row[0] for row in views),default=-1):
                        Image.fromarray(pixels[::-1]).save(diagnostic)
                    views.append([ratio,key,frame,float(yaw),pitch,int(inside),int(figure)])
            results[key]=dict(section=worst,crossings=hits,floor=floor,hand_gap=hand_gap,
                              contacts_mm=hold, inside=max(v[0] for v in views if v[1]==key))
            print(key,json.dumps(results[key]),flush=True)
    worst_views=sorted(views,reverse=True)[:5]
    print("Worst views",json.dumps(worst_views))
    report.write_text(json.dumps(dict(clips=results,worst_views=worst_views,views=len(views)),indent=2))
    return worst_views[0][0]<=.1 and all(row["section"][0]>=.8 and not row["crossings"]
                       and row["floor"]>=0 and row["hand_gap"]<.006
                       and max(map(abs,row["contacts_mm"].values()))<=3 for row in results.values())


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("glb",type=Path)
    parser.add_argument("--report",required=True,type=Path)
    parser.add_argument("--diagnostic",type=Path)
    parser.add_argument("--clip")
    args=parser.parse_args()
    raise SystemExit(0 if check(args.glb,args.report,args.diagnostic,args.clip) else 1)
