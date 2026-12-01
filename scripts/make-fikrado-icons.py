#!/usr/bin/env python3
# Makes every FIKRADO Studio icon and splash asset from the official logo (branding/fikrado_studio_logo.png).
# Run from the repository root: python3 scripts/make-fikrado-icons.py
from PIL import Image, ImageDraw, ImageFilter, ImageChops
import numpy as np, os
import sys
SRC=Image.open(sys.argv[1] if len(sys.argv)>1 else 'branding/fikrado_studio_logo.png').convert('RGBA')
NAVY=(0x10,0x17,0x2B,255)
# The central symbol (film-strip F + play) lifted off the artwork's navy by colour distance:
# its own pixels, unchanged, with a clean alpha edge. The wordmark and the corner waves stay out.
BOX=(360,125,915,712)
src=np.asarray(SRC).astype(float)
dist=np.sqrt(((src[...,:3]-np.array([14,20,44.]))**2).sum(-1))
alpha=np.clip((dist-25)/(70-25),0,1)
region=np.zeros_like(alpha); region[BOX[1]:BOX[3],BOX[0]:BOX[2]]=1
alpha*=region
ys,xs=np.nonzero(alpha>0.5)
x0,x1,y0,y1=xs.min(),xs.max(),ys.min(),ys.max()
print('symbol bbox',x0,x1,y0,y1)
out=src.copy(); out[...,3]=alpha*255
sym=Image.fromarray(out.astype(np.uint8)).crop((x0-4,y0-4,x1+5,y1+5))
w,h=sym.size
SYM_CENTER=(w/2,h/2)
SYM_H=max(w,h)
def place(canvas_px, symbol_px):
    s=symbol_px/SYM_H
    im=sym.resize((round(w*s),round(h*s)),Image.LANCZOS)
    c=Image.new('RGBA',(canvas_px,canvas_px),(0,0,0,0))
    x=round(canvas_px/2-SYM_CENTER[0]*s); y=round(canvas_px/2-SYM_CENTER[1]*s)
    c.alpha_composite(im,(x,y)); return c

def mono(img):
    a=np.asarray(img).astype(float)
    lum=0.2126*a[...,0]+0.7152*a[...,1]+0.0722*a[...,2]
    al=np.clip((lum-45)/(140-45),0,1)*(a[...,3]/255)
    out=np.zeros(a.shape,np.uint8); out[...,:3]=255; out[...,3]=(al*255).astype(np.uint8)
    return Image.fromarray(out)

R='app/src/main/res'
dens={'mdpi':1,'hdpi':1.5,'xhdpi':2,'xxhdpi':3,'xxxhdpi':4}
for name,k in dens.items():
    os.makedirs(f'{R}/drawable-{name}',exist_ok=True); os.makedirs(f'{R}/mipmap-{name}',exist_ok=True)
    fg=place(round(108*k), 50*k)          # 50 dp symbol on a 108 dp layer: inside the 66 dp safe zone
    fg.save(f'{R}/drawable-{name}/ic_launcher_foreground.png',optimize=True)
    mono(fg).save(f'{R}/drawable-{name}/ic_launcher_monochrome.png',optimize=True)
    # Legacy (pre-adaptive) icons: 48 dp, square and round
    n=round(48*k); big=place(n*4, 31*k*4)
    bg=Image.new('RGBA',(n*4,n*4),NAVY); bg.alpha_composite(big)
    sq=Image.new('L',(n*4,n*4),0); ImageDraw.Draw(sq).rounded_rectangle([0,0,n*4-1,n*4-1],radius=n*4*0.22,fill=255)
    rd=Image.new('L',(n*4,n*4),0); ImageDraw.Draw(rd).ellipse([0,0,n*4-1,n*4-1],fill=255)
    for suffix,m in (('',sq),('_round',rd)):
        out=bg.copy(); out.putalpha(m); out.resize((n,n),Image.LANCZOS).save(f'{R}/mipmap-{name}/ic_launcher{suffix}.png',optimize=True)
# Splash: 288 dp canvas, symbol ~150 dp (inside the 192 dp circle Android 12+ shows)
os.makedirs(f'{R}/drawable-nodpi',exist_ok=True)
place(1152, 135*4).save(f'{R}/drawable-nodpi/fikrado_splash_symbol.png',optimize=True)
# Full logo, unchanged pixels (lossless WebP)
SRC.save(f'{R}/drawable-nodpi/fikrado_logo_full.webp','WEBP',lossless=True,quality=100)
# Store icon 512 px
st=Image.new('RGBA',(2048,2048),NAVY); st.alpha_composite(place(2048,int(2048*0.62))); st.resize((512,512),Image.LANCZOS).save('fastlane/metadata/android/en-US/images/icon.png')
print('ok')
