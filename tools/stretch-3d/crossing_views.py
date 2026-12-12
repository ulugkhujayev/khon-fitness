"""Locate the exposed portions of intersecting triangles at the published camera angles."""
import argparse
import ctypes
import json
import subprocess
import tempfile
from pathlib import Path

import numpy as np

from crossings import crossing_pairs
from guards import region_pairs, regions
from cycle import COUNT, LAST
from measure import Clip
from sources import HERE, digest


def camera_axes(yaw, pitch):
    a, e = np.radians([yaw, pitch])
    view = np.array([np.sin(a)*np.cos(e), np.sin(e), np.cos(a)*np.cos(e)])
    right = np.array([np.cos(a),0,-np.sin(a)])
    return np.column_stack([right, np.cross(view,right), view])


def inspect(path, key, occluded):
    clip = Clip(path,key)
    part, = clip.parts
    rest = clip.parts[part][0][clip.indices[part]]
    ids = np.unique(rest.round(6),axis=0,return_inverse=True)[1].reshape(-1,3)
    groups = regions(rest)
    result = {}
    for frame in range(COUNT):
        time = frame/LAST
        triangles = clip.points(clip.transforms(time),time)[part][clip.indices[part]].reshape(-1,3,3)
        segments, labels = [], []
        for a,b in region_pairs(key):
            rows = crossing_pairs(triangles[groups[a]],triangles[groups[b]],ids[groups[a]],ids[groups[b]],segments)
            labels.extend([f'{a}/{b}']*len(rows))
        if not segments:
            continue
        labels = np.asarray(labels)
        edges = np.concatenate(segments)
        direction = edges[:,1]-edges[:,0]
        lengths = np.linalg.norm(direction,axis=1)
        counts = np.maximum(3,np.ceil(lengths/.0005).astype(int))
        line = np.repeat(np.arange(len(edges)),counts)
        step = np.arange(len(line)) - np.repeat(np.cumsum(counts)-counts,counts)
        samples = edges[line,0] + ((step+.5)/counts[line])[:,None]*direction[line]
        seen = np.zeros(len(edges),bool)
        witnesses = {}
        for yaw,pitch in [((328+45*i)%360,10) for i in range(8)]+[(328,55),(148,55)]:
            axes = camera_axes(yaw,pitch)
            points = samples@axes
            order = np.argsort(points[:,0])
            hidden = np.zeros(len(samples),np.uint8)
            occluded(len(triangles),np.ascontiguousarray(triangles@axes),len(points),np.ascontiguousarray(points[order]),hidden)
            exposed = np.bincount(line[order[hidden==0]],minlength=len(edges))
            seen |= exposed>0
            for label in np.unique(labels):
                row = result.setdefault(label,dict(total=0,exposed=0,longest_mm=0.))
                span = np.where(labels==label,lengths*exposed/counts,0.)
                idx = span.argmax()
                length = float(span[idx]*1000)
                if label not in witnesses or length > witnesses[label]['length']:
                    witnesses[label] = dict(length=length,yaw=yaw,pitch=pitch,point=edges[idx].mean(0).tolist())
                if span[idx]*1000 > row['longest_mm']:
                    row.update(longest_mm=float(span[idx]*1000),frame=frame,yaw=yaw,pitch=pitch,
                               point=edges[idx].mean(0).tolist())
        for label in np.unique(labels):
            result[label]['total'] += int((labels==label).sum())
            exposed = int(((labels==label)&seen).sum())
            result[label]['exposed'] += exposed
            if exposed:
                result[label].setdefault('frames',{})[frame] = dict(exposed=exposed,**witnesses[label])
    return result


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('glb',type=Path)
    parser.add_argument('report',type=Path)
    args=parser.parse_args()
    with tempfile.TemporaryDirectory() as folder:
        lib=Path(folder)/'rays.so'
        subprocess.run(['cc','-O3','-shared','-fPIC',HERE/'crossing_rays.c','-o',lib],check=True)
        test=ctypes.CDLL(str(lib)).occluded
        doubles=np.ctypeslib.ndpointer(np.float64,flags='C_CONTIGUOUS')
        test.argtypes=[ctypes.c_int,doubles,ctypes.c_int,doubles,np.ctypeslib.ndpointer(np.uint8,flags='C_CONTIGUOUS')]
        report={'sha256':digest(args.glb),'clips':{}}
        for key in ('hipflexor','wgs','needle','ninety','catcow','fold','elephant','plow','shoulderir'):
            report['clips'][key]=inspect(args.glb,key,test)
            print(key,json.dumps(report['clips'][key]),flush=True)
        args.report.write_text(json.dumps(report,indent=2))
