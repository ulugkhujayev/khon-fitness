"""Assemble the full-resolution renders and attach their source hash."""
import argparse
import shutil
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
from PIL.PngImagePlugin import PngInfo

from sources import OUTPUT, PROOF, WORK, digest, disk_guard


def font():
    return ImageFont.truetype("Arial.ttf",24)


def save_sheet(rows,path,sha):
    disk_guard()
    widths=[sum(im.width+10 for _,im in row) for row in rows]
    heights=[max(im.height for _,im in row)+50 for row in rows]
    sheet=Image.new("RGB",(max(widths),sum(heights)),(17,19,22))
    draw=ImageDraw.Draw(sheet)
    y=0
    for row,h in zip(rows,heights):
        x=0
        for label,im in row:
            draw.text((x+6,y+5),label,fill="white",font=font())
            sheet.paste(im.convert("RGB"),(x,y+38))
            x+=im.width+10
        y+=h
    meta=PngInfo()
    meta.add_text("man.glb SHA-256",sha)
    sheet.save(path,pnginfo=meta,compress_level=3)


def tile(folder,key,frame,view,label):
    with Image.open(folder/f"{key}-{frame}-{view}.png") as im:
        return label,im.copy()


def assemble(round_id,publish=False):
    candidate=WORK/"candidates"/round_id
    frames=candidate/"frames"
    sha=digest(candidate/"man.glb")
    if (frames/"sha256").read_text()!=sha or (publish and digest(OUTPUT/"man.glb")!=sha):
        raise ValueError("Render source differs from candidate")
    keys=["hipflexor","wgs","needle","ninety","catcow","fold","elephant","plow","shoulderir"]
    sheets=candidate/"sheets"
    sheets.mkdir(exist_ok=True)
    if (frames/'dress-front.png').exists():
        rows=[[(view,Image.open(frames/f'dress-{view}.png')) for view in ('front','back','left','right')]]
        save_sheet(rows,sheets/'dress.png',sha)
        if not (frames/'fold-30-orbit0.png').exists():
            return
    if not (frames/"fold-0-orbit0.png").exists():
        rows=[[tile(frames,key,30,n,key+" / "+label) for n,label in
               [("orbit0","app"),("orbit3","rear quarter"),("head-front","face")]] for key in keys]
        save_sheet(rows,sheets/"focused.png",sha)
        return
    for key in keys:
        rows=[]
        for frame,phase,n in [(0,"Start",4),(15,"Middle",4),(30,"Hold",10)]:
            views=[]
            for i in range(n):
                angle=(328+i*(90 if n==4 else 45))%360 if i<8 else (328 if i==8 else 148)
                elev=10 if i<8 else 55
                label=f"{phase}   {angle}° / {elev}°"
                views.append(tile(frames,key,frame,"orbit"+str(i),label))
            rows.extend(views[i:i+4] for i in range(0,n,4))
        save_sheet(rows,sheets/f"orbit-{key}.png",sha)
    names=["front","left","right","back","app"]
    rows=[[tile(frames,k,30,"head-"+name,k+" / "+name) for name in names] for k in keys]
    save_sheet(rows,sheets/"heads.png",sha)
    angles=[tile(frames,"elephant",30,"detail-"+view,view.title()) for view in ("front","back","side")]
    save_sheet([angles],sheets/"elephant-angles.png",sha)
    if publish:
        PROOF.mkdir(parents=True, exist_ok=True)
        for file in sheets.glob("*.png"):
            shutil.copy2(file,PROOF/file.name)


if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("round")
    p.add_argument("--publish",action="store_true")
    a=p.parse_args()
    assemble(a.round,a.publish)
