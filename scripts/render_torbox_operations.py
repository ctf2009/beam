from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
out=Path(__file__).resolve().parents[1] / 'docs/diagrams'
def font(n):
 for name in ('DejaVuSans.ttf','segoeui.ttf'):
  try: return ImageFont.truetype(name,n)
  except OSError: pass
 raise RuntimeError('Install DejaVu Sans or Segoe UI to render the diagrams')
def canvas(h,title,subtitle):
 im=Image.new('RGB',(1600,h),'#f6f8fc'); d=ImageDraw.Draw(im)
 d.text((800,24),title,font=font(33),anchor='mt',fill='#18344e')
 d.text((800,75),subtitle,font=font(22),anchor='mt',fill='#586c82')
 return im,d
def box(d,x,y,w,h,lines,color='#e5efff'):
 d.rounded_rectangle((x,y,x+w,y+h),radius=14,fill=color,outline='#55759a',width=2)
 for i,s in enumerate(lines): d.text((x+w/2,y+14+31*i),s,font=font(23),anchor='mt',fill='#18344e')
def arrow(d,x,y,xx,yy):
 d.line((x,y,xx,yy),fill='#426c93',width=3)
 if y==yy:
  sign=1 if xx>x else -1
  d.polygon([(xx,yy),(xx-sign*12,yy-6),(xx-sign*12,yy+6)],fill='#426c93')
 else: d.polygon([(xx,yy),(xx-6,yy-12),(xx+6,yy-12)],fill='#426c93')

im,d=canvas(1320,'TorBox execution: incremental requested links first','January 2027 | 3 candidate workers; one shared request-local account scan')
box(d,200,110,1200,125,['Authenticate, read caches, resolve missing metadata / discovery','Validate releases; check cached hashes; mapping misses share one account cursor','At most 50 pages of 200 rows, within deadline; retain only matching inventory rows'])
box(d,50,285,720,100,['A: account-ID mapping miss','Shared scan reaches short final page: A absent'])
box(d,830,285,720,100,['B: account-ID mapping miss','Same scan retained B: reuse its fresh row'])
arrow(d,410,385,410,425);arrow(d,1190,385,1190,425)
box(d,50,425,720,120,['Attach with add_only_if_cached=true','Fetch targeted inventory; validate flags and files','Save encrypted account-ID mapping'])
box(d,830,425,720,120,['Validate and reuse that row directly','No attachment or second targeted inventory GET','Save encrypted account-ID mapping'])
arrow(d,410,545,410,585);arrow(d,1190,545,1190,585)
box(d,50,585,720,110,['Match A; apply preferences and caps','Resolve requested-episode links immediately','Other candidate inventories may still be running'])
box(d,830,585,720,110,['Match B; apply preferences and caps','Resolve requested-episode links immediately','Other candidate inventories may still be running'])
box(d,200,760,1200,100,['Collect outcomes serially; rank and deduplicate requested streams','Shared link capacity: 100 less retained usable links'])
box(d,50,930,720,140,['FAST ON: target met?','Stop new work; cancel and join owned workers','Never fetch optional sibling links','Target unmet? Return fewer after exhaustion'],'#dff4e8')
box(d,830,930,720,140,['FAST OFF: requested phase settled?','Then fetch siblings using remaining capacity','Reuse matched inventories; no extra inventory call','Never let siblings starve the requested episode'],'#fff0d9')
box(d,200,1140,1200,115,['Check deadline / revision; commit permitted private successes','Shared evidence only from a fresh complete pass','Return one Stremio response; no detached background completion'])
d.line((800,235,800,250,410,250),fill='#426c93',width=3)
d.line((800,250,1190,250),fill='#426c93',width=3)
arrow(d,410,250,410,285);arrow(d,1190,250,1190,285)
d.line((410,695,410,725,800,725),fill='#426c93',width=3)
d.line((1190,695,1190,725,800,725),fill='#426c93',width=3)
arrow(d,800,725,800,760)
d.line((800,860,800,895,410,895),fill='#426c93',width=3)
d.line((800,895,1190,895),fill='#426c93',width=3)
arrow(d,410,895,410,930);arrow(d,1190,895,1190,930)
d.line((410,1070,410,1105,800,1105),fill='#426c93',width=3)
d.line((1190,1070,1190,1105,800,1105),fill='#426c93',width=3)
arrow(d,800,1105,800,1140)
im.save(out/'torbox-operations.png')
