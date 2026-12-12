import json
import struct
import numpy as np
from geometry import MatMesh, normal

def mat():
    perimeter=[]
    radius=.042
    for cx,cz,start in [(.548,1.118,0),(-.548,1.118,90),(-.548,-1.118,180),(.548,-1.118,270)]:
        for angle in np.linspace(start,start+90,10):
            a=np.deg2rad(angle)
            perimeter.append([cx,cz,np.cos(a),np.sin(a)])
    pts=[]
    uv=[]
    faces=[]
    length=len(perimeter)
    for y,r in [(-.013,radius-.003),(-.011,radius),(-.002,radius),(0,radius-.0025)]:
        for x,z,dx,dz in perimeter:
            px,pz=x+r*dx,z+r*dz
            pts.append([px,y,pz])
            uv.append([px*1.65,pz*1.65])
    for j in range(3):
        for i in range(length):
            a=j*length+i;b=j*length+(i+1)%length
            faces.extend([(a,a+length,b+length),(a,b+length,b)])
    for i in range(1,length-1):
        faces.extend([(0,i,i+1),(3*length,3*length+i+1,3*length+i)])
    positions=np.array(pts)
    indices=np.array(faces)
    mesh=MatMesh(positions,indices,np.array(uv),normal(positions,indices))
    mesh.n[3*length:]=[0,1,0]
    mesh.n[:length]=[0,-1,0]
    return mesh


class Binary:
    def __init__(self):
        self.doc={'asset':{'version':'2.0','generator':'Stretch studio',
                           'copyright':'Rocketbox avatar. Copyright (c) 2020 Microsoft. MIT License.'},
                  'scene':0,'scenes':[{'nodes':[]}],'nodes':[],'meshes':[],'skins':[],'materials':[],
                  'samplers':[{'wrapS':10497,'wrapT':10497,'minFilter':9987,'magFilter':9729},
                              {'wrapS':33071,'wrapT':33071,'minFilter':9987,'magFilter':9729}],
                  'textures':[],'images':[],'animations':[],'accessors':[],'bufferViews':[]}
        self.buf=bytearray()

    def add(self,key,obj):
        arr=self.doc[key]
        arr.append(obj)
        return len(arr)-1

    def view(self,data,target=None,stride=None):
        v={'buffer':0,'byteOffset':len(self.buf),'byteLength':len(data)}
        if target:
            v['target']=target
        if stride:
            v['byteStride']=stride
        self.buf.extend(data)
        self.buf.extend(b'\0'*(-len(self.buf)%4))
        return self.add('bufferViews',v)

    def accessor(self,arr,typ,component=5126,target=None,bounds=False,normalized=False):
        dtype={5126:'<f4',5125:'<u4',5123:'<u2',5121:'u1'}[component]
        arr=np.ascontiguousarray(arr,dtype=dtype)
        a={'bufferView':self.view(arr.tobytes(),target),'count':len(arr),'componentType':component,'type':typ}
        if bounds:
            a.update(min=arr.reshape(len(arr),-1).min(0).tolist(),max=arr.reshape(len(arr),-1).max(0).tolist())
        if normalized:
            a['normalized']=True
        return self.add('accessors',a)

    def texture(self,name,data):
        mime='image/png' if data.startswith(b'\x89PNG') else 'image/jpeg'
        i=self.add('images',{'name':name,'mimeType':mime,'bufferView':self.view(data)})
        return self.add('textures',{'source':i,'sampler':1 if name in ['glow','iris','wave strands'] else 0})

    def encode(self):
        self.doc['buffers']=[{'byteLength':len(self.buf)}]
        text=json.dumps(self.doc,separators=(',',':'),allow_nan=False).encode()
        text+=b' '*(-len(text)%4)
        data=struct.pack('<4sIIII',b'glTF',2,28+len(text)+len(self.buf),len(text),0x4e4f534a)
        return data+text+struct.pack('<II',len(self.buf),0x004e4942)+self.buf

    def write(self,path):
        path.write_bytes(self.encode())
